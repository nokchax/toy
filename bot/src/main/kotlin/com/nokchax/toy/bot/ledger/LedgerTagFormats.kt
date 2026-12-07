package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.ledger.LedgerFormats.money
import com.nokchax.toy.common.ledger.summary.Total
import com.nokchax.toy.common.ledger.tag.TagReport
import com.nokchax.toy.common.ledger.tag.TagSummary
import com.nokchax.toy.common.ledger.tag.TagView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** /lg tag: 태그 목록 · 보고서 · 붙이기 결과 */
object LedgerTagFormats {
    private val DAY = DateTimeFormatter.ofPattern("MM-dd(E)", Locale.KOREAN)
    private val TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm")
    private val PERIOD = DateTimeFormatter.ofPattern("M/d")

    /** 텔레그램 메시지 한도(4096자) 안에 들어가게 보여 줄 결제 수 */
    private const val MAX_PAYMENTS = 40

    const val HELP = "보기: /lg tag 공주여행\n" +
        "기간: /lg tag 공주여행 12/5~12/7 (그 기간 결제에 붙고, 새로 들어오는 결제에도 붙는다)\n" +
        "붙이기 · 떼기: /lg tag add <결제 id> 공주여행 · /lg tag rm <결제 id> 공주여행\n" +
        "지우기: /lg tag del 공주여행 (결제는 그대로)"

    /** 결제 목록 한 줄 뒤에 붙인다: " 🔖공주여행" */
    fun labels(tags: List<String>): String = tags.joinToString("") { " 🔖$it" }

    private fun period(startsOn: LocalDate?, endsOn: LocalDate?): String = when {
        startsOn == null || endsOn == null -> ""
        startsOn == endsOn -> " (${startsOn.format(PERIOD)})"
        else -> " (${startsOn.format(PERIOD)}~${endsOn.format(PERIOD)})"
    }

    private fun Total.line() = "${amount.money("KRW")} (${count}건)" + if (unconverted > 0) " + 환산 전 외화 ${unconverted}건" else ""

    fun list(tags: List<TagSummary>): String = buildString {
        if (tags.isEmpty()) {
            append("🔖 태그가 없다옹\n\n$HELP")
            return@buildString
        }
        append("🔖 태그 ${tags.size}개")
        tags.forEach { append("\n${it.name}${period(it.startsOn, it.endsOn)} · ${it.total.line()}") }
        append("\n\n$HELP")
    }

    fun changed(tag: TagView, message: String): String = "🔖 ${tag.name}${period(tag.startsOn, tag.endsOn)} $message (붙은 결제 ${tag.payments}건)\n보기: /lg tag ${tag.name}"

    fun report(r: TagReport): String = buildString {
        append("🔖 ${r.name}${period(r.startsOn, r.endsOn)}")
        if (r.payments.isEmpty()) {
            append("\n붙은 결제가 없다옹")
            if (r.startsOn == null) append("\n기간을 주면 그 기간 결제에 붙는다옹: /lg tag ${r.name} 12/5~12/7")
            return@buildString
        }
        append("\n합계 ${r.total.line()}")
        append(LedgerSummaryFormats.categories("분류별", r.categories))
        if (r.days.size > 1) {
            append("\n\n날짜별")
            r.days.forEach { append("\n${it.date.format(DAY)} ${it.total.line()}") }
        }
        append("\n\n결제")
        r.payments.take(MAX_PAYMENTS).forEach {
            append("\n#${it.transactionId} ${it.paidAt.format(TIME)} ${it.merchant ?: "(가맹점 모름)"} ${it.amount.money(it.currency)}")
            if (it.currency != "KRW") it.amountKrw?.let { krw -> append(" (≈${krw.money("KRW")})") }
            it.category?.let { category -> append(" (${category.label})") }
            if (it.canceled) append(" (취소)")
        }
        if (r.payments.size > MAX_PAYMENTS) append("\n… 외 ${r.payments.size - MAX_PAYMENTS}건")
        append("\n\n상관없는 결제 떼기: /lg tag rm <결제 id> ${r.name}")
    }
}
