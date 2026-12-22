package com.nokchax.toy.crawl.engine

import com.nokchax.toy.common.domain.crawl.NotifyMode
import com.nokchax.toy.common.domain.notification.NotificationMessage
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.crawl.extract.ExtractedItem
import com.nokchax.toy.crawl.extract.SNAPSHOT_LINE_LENGTH
import java.math.BigDecimal
import java.math.RoundingMode

object MessageRenderer {

    fun items(name: String, mode: NotifyMode, items: List<ExtractedItem>, maxItems: Int): String {
        val header = when (mode) {
            NotifyMode.NEW_ITEMS -> "🔔 [$name] 새 항목 ${items.size}개"
            NotifyMode.CHANGED -> "🔄 [$name] 결과가 바뀌었다옹 (${items.size}개)"
            NotifyMode.ALWAYS -> "📋 [$name] ${items.size}개"
        }
        if (items.isEmpty()) return "$header\n(조건에 맞는 항목 없음)"

        val builder = StringBuilder(header).append('\n')
        val shown = items.take(maxItems)
        for (item in shown) {
            val line = buildString {
                append("\n• ").append(item.text)
                item.url?.let { append('\n').append(it) }
            }
            if (builder.length + line.length > NotificationMessage.MAX_LENGTH - REST_LENGTH) break
            builder.append(line)
        }

        val rest = items.size - shown.size
        if (rest > 0) builder.append("\n\n…외 ${rest}개")

        return builder.toString()
    }

    fun changed(name: String, previous: List<String>?, current: List<ExtractedItem>, maxItems: Int): String {
        if (previous == null) return items(name, NotifyMode.CHANGED, current, maxItems)
        val before = previous.filter { it.isNotBlank() }
        if (before.size == 1 && current.size == 1) return valueChanged(name, before.single(), current.single())

        val after = current.map { it.snapshotLine() }
        val added = current.filter { it.snapshotLine() !in before }
        val removed = before.filter { it !in after }
        if (added.isEmpty() && removed.isEmpty()) return reordered(name, current, maxItems)

        return buildString {
            append("🔄 [$name] 결과가 바뀌었다옹 (추가 ${added.size} · 사라짐 ${removed.size})")
            section(added, maxItems) { "\n+ ${it.text}${it.url?.let { url -> "\n  $url" } ?: ""}" }
            section(removed, maxItems) { "\n- $it" }
        }.ellipsis(NotificationMessage.MAX_LENGTH)
    }

    /** 마지막 숫자의 변동폭. 숫자가 없거나 그대로면 null */
    fun delta(before: String, after: String): String? {
        val old = lastNumber(before) ?: return null
        val new = lastNumber(after) ?: return null
        val diff = new - old
        if (diff.signum() == 0) return null
        val sign = if (diff.signum() > 0) "+" else "-"
        return "$sign${"%,d".format(diff.abs().toBigInteger())}${percent(sign, diff, old)}"
    }

    fun disabled(name: String, crawlId: Long, failures: Int, error: String?): String = "⚠️ [$name] 크롤이 ${failures}번 연속 실패해서 껐다옹\n마지막 오류: ${error ?: "알 수 없음"}\n\n다시 켜려면 /crawl on $crawlId"

    private fun valueChanged(name: String, before: String, item: ExtractedItem): String {
        val after = item.snapshotLine()
        return buildString {
            append("🔄 [$name] 값이 바뀌었다옹\n")
            append("\n이전: $before")
            append("\n현재: $after")
            delta(before, after)?.let { append("\n변동: $it") }
            item.url?.let { append("\n$it") }
        }.ellipsis(NotificationMessage.MAX_LENGTH)
    }

    private fun reordered(name: String, current: List<ExtractedItem>, maxItems: Int): String = items(name, NotifyMode.CHANGED, current, maxItems).replaceFirst("결과가 바뀌었다옹", "순서나 링크가 바뀌었다옹")

    private fun ExtractedItem.snapshotLine(): String = text.ellipsis(SNAPSHOT_LINE_LENGTH)

    private fun <T> StringBuilder.section(list: List<T>, maxItems: Int, line: (T) -> String) {
        if (list.isEmpty()) return
        append("\n")
        list.take(maxItems).forEach { append(line(it)) }
        if (list.size > maxItems) append("\n…외 ${list.size - maxItems}개")
    }

    private fun percent(sign: String, diff: BigDecimal, old: BigDecimal): String {
        if (old.signum() == 0) return ""
        val percent = diff.abs().multiply(BigDecimal(100)).divide(old.abs(), 1, RoundingMode.HALF_UP)
        return " (%s%.1f%%)".format(sign, percent)
    }

    private fun lastNumber(text: String): BigDecimal? = NUMBER.findAll(text).lastOrNull()?.value?.replace(",", "")?.toBigDecimalOrNull()

    private val NUMBER = Regex("""-?\d[\d,]*(\.\d+)?""")

    /** '…외 N개' 를 붙일 자리 */
    private const val REST_LENGTH = 40
}
