package com.nokchax.toy.crawl.engine

import com.nokchax.toy.common.domain.crawl.NotifyMode
import com.nokchax.toy.common.domain.notification.NotificationMessage
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.crawl.extract.ExtractedItem
import com.nokchax.toy.crawl.extract.SNAPSHOT_LINE_LENGTH
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.min

object MessageRenderer {

    fun items(name: String, mode: NotifyMode, items: List<ExtractedItem>, maxItems: Int): String {
        val title = mode.titleOf(name, items.size)
        if (items.isEmpty()) return "$title\n(조건에 맞는 항목 없음)"

        return buildString {
            append(title).append('\n')
            val shown = appendWhileFits(items.take(maxItems).map { it.bullet() })
            val rest = items.size - shown
            if (rest > 0) append("\n\n…외 ${rest}개")
        }
    }

    fun changed(name: String, previous: List<String>?, current: List<ExtractedItem>, maxItems: Int): String {
        if (previous == null) return items(name, NotifyMode.CHANGED, current, maxItems)
        val before = previous.filter { it.isNotBlank() }
        if (before.size == 1 && current.size == 1) return valueChanged(name, before.single(), current.single())

        val after = current.map { it.snapshotLine() }
        val added = current.filter { it.snapshotLine() !in before }
        val removed = before.filter { it !in after }
        if (added.isEmpty() && removed.isEmpty()) return reordered(name, current, maxItems)
        return addedAndRemoved(name, added, removed, maxItems)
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

    private fun ExtractedItem.bullet(): String = "\n• $text" + (url?.let { "\n$it" } ?: "")

    /** [limit] 를 넘기는 줄이 나오면 거기서 멈추고, 붙인 줄 수를 돌려준다 */
    private fun StringBuilder.appendWhileFits(lines: List<String>, limit: Int = NotificationMessage.MAX_LENGTH): Int {
        lines.forEachIndexed { index, line ->
            if (length + line.length > limit - REST_LENGTH) return index
            append(line)
        }
        return lines.size
    }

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

    private fun addedAndRemoved(name: String, added: List<ExtractedItem>, removed: List<String>, maxItems: Int): String {
        val addedLines = added.take(maxItems).map { it.addedLine() }
        val removedLines = removed.take(maxItems).map { "\n- $it" }
        return buildString {
            append("🔄 [$name] 결과가 바뀌었다옹 (추가 ${added.size} · 사라짐 ${removed.size})")
            section(addedLines, added.size, limit = NotificationMessage.MAX_LENGTH - roomFor(removedLines))
            section(removedLines, removed.size, limit = NotificationMessage.MAX_LENGTH)
        }
    }

    private fun ExtractedItem.addedLine(): String = "\n+ $text" + (url?.let { "\n  $it" } ?: "")

    /** 뒤에 붙일 [lines] 몫으로 남겨 둘 자리. 남은 자리의 절반을 넘지 않는다 */
    private fun StringBuilder.roomFor(lines: List<String>): Int = min(sectionLength(lines), (NotificationMessage.MAX_LENGTH - length) / 2)

    /** [limit] 안에 들어가는 줄까지만 붙이고 빠진 수를 말한다. 첫 줄은 길면 줄여서라도 보여 준다 */
    private fun StringBuilder.section(lines: List<String>, total: Int, limit: Int) {
        if (total == 0) return
        append("\n")
        val firstShortened = lines.take(1).map { it.ellipsis(limit - REST_LENGTH - length) } + lines.drop(1)
        val rest = total - appendWhileFits(firstShortened, limit)
        if (rest > 0) append("\n…외 ${rest}개")
    }

    private fun sectionLength(lines: List<String>): Int = if (lines.isEmpty()) 0 else 1 + lines.sumOf { it.length } + REST_LENGTH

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
