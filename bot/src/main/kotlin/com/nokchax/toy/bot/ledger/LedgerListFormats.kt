package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.ledger.LedgerFormats.TIME
import com.nokchax.toy.bot.ledger.LedgerFormats.withKrw
import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.function.won
import com.nokchax.toy.common.ledger.money
import com.nokchax.toy.common.ledger.query.RawMessageView
import com.nokchax.toy.common.ledger.query.TransactionView
import com.nokchax.toy.common.ledger.question.QuestionView
import com.nokchax.toy.common.ledger.summary.LedgerSummaryService
import com.nokchax.toy.common.ledger.withdrawal.WithdrawalTarget
import java.math.BigDecimal

/** 결제 · 질문 · 원문 · 출금 상대 목록 */
object LedgerListFormats {
    fun transactions(title: String, list: List<TransactionView>): String {
        if (list.isEmpty()) return "🧾 $title 결제가 없다옹"
        return buildString {
            append(totals(title, list.filter { it.canceledAt == null }))
            appendLine()
            list.take(MAX_LIST).forEach { append("\n${transaction(it)}") }
            if (list.size > MAX_LIST) append("\n… 외 ${list.size - MAX_LIST}건")
        }
    }

    fun openList(questions: List<QuestionView>): String {
        if (questions.isEmpty()) return "답을 기다리는 질문이 없다옹"
        return "🧾 답을 기다리는 결제 ${questions.size}건" +
            questions.joinToString("") { "\n#${it.id} ${it.paidAt.format(TIME)} ${LedgerFormats.payment(it)}" } +
            "\n\n질문 메시지에 답장하면 그 결제에 기록한다옹\n결제 목록은 /lg list"
    }

    fun questionList(questions: List<QuestionView>, status: LedgerQuestionStatus?, limit: Int): String = buildString {
        append("❓ 질문${status?.let { " ($it)" } ?: ""} 최근 ${minOf(limit, questions.size)}건")
        if (questions.isEmpty()) append("\n없다옹")
        questions.take(limit).forEach { q ->
            append("\n#${q.id} ${q.paidAt.format(TIME)} ${LedgerFormats.payment(q)} · ${q.status}")
            q.answer?.let { append("\n   └ ").append(it.ellipsis(SHORT_TEXT_LENGTH)) }
        }
    }

    fun rawMessages(list: List<RawMessageView>, status: LedgerParseStatus?, limit: Int): String = buildString {
        append("📨 알림 원문${status?.let { " ($it)" } ?: ""} 최근 ${minOf(limit, list.size)}건")
        if (list.isEmpty()) append("\n없다옹")
        list.take(limit).forEach { append("\n\n").append(rawMessage(it)) }
    }

    fun rawMessage(m: RawMessageView): String = buildString {
        append("#${m.id} ${m.receivedAt.format(TIME)} ${m.sender ?: "-"} · ${m.parseStatus}")
        m.parseError?.let { append(" (").append(it.ellipsis(SHORT_TEXT_LENGTH)).append(')') }
        append("\n").append(m.body.replace('\n', ' ').ellipsis(RAW_BODY_LENGTH))
    }

    fun withdrawals(list: List<WithdrawalTarget>, usage: String): String = if (list.isEmpty()) {
        "🏦 출금을 결제로 넣는 상대가 없다옹\n$usage"
    } else {
        "🏦 출금을 결제로 넣는 상대\n" + list.joinToString("\n") { "· ${it.counterparty} → ${it.name} (${it.category ?: "분류 없음"})" }
    }

    fun withdrawalAdded(target: WithdrawalTarget): String = "🏦 다음 출금부터 ${target.counterparty} 로 나가는 돈을 ${target.name} (${target.category}) 로 넣는다옹"

    private fun totals(title: String, live: List<TransactionView>): String = buildString {
        val (converted, unconverted) = live.partition { it.amountKrw != null }
        append("🧾 $title 결제 ${live.size}건 · 합계 ${converted.totalKrw()}")
        if (converted.any { it.currency != LedgerTransaction.KRW }) append(" (외화 환산 포함)")
        unconverted.groupBy { it.currency }.forEach { (currency, payments) -> append(" + ${payments.sumOf { it.amount }.money(currency)} (환산 전)") }
        if (converted.any { it.category != null }) append("\n${majorTotals(converted)}")
    }

    private fun majorTotals(payments: List<TransactionView>): String = payments.groupBy { it.category?.major ?: LedgerSummaryService.UNCATEGORIZED }
        .largestFirst()
        .joinToString(" · ") { (major, inMajor) ->
            val minors = minorTotals(inMajor)
            "$major ${inMajor.totalKrw()}" + if (minors.isEmpty()) "" else " ($minors)"
        }

    private fun minorTotals(payments: List<TransactionView>): String = payments.filter { it.category?.minor != null }
        .groupBy { it.category!!.minor!! }
        .largestFirst()
        .joinToString(", ") { (minor, inMinor) -> "$minor ${inMinor.totalKrw()}" }

    private fun Map<String, List<TransactionView>>.largestFirst() = entries.sortedByDescending { (_, payments) -> payments.sumKrw() }

    private fun List<TransactionView>.sumKrw(): BigDecimal = sumOf { it.amountKrw!! }

    private fun List<TransactionView>.totalKrw(): String = sumKrw().won()

    private fun transaction(t: TransactionView): String = buildString {
        append("${t.paidAt.format(TIME)} ${t.merchant ?: LedgerMerchant.UNKNOWN_NAME} ${withKrw(t.amount, t.currency, t.amountKrw)}")
        if (t.canceledAt != null) append(" (취소)")
        append(LedgerTagFormats.labels(t.tags))
        append(bought(t))
    }

    /** 품목이 정리됐으면 품목, 아니면 답, 아직 답이 없으면 ❔ */
    private fun bought(t: TransactionView): String = when {
        t.items.isNotEmpty() -> " → ${t.items.joinToString(", ") { it.name }.ellipsis(BOUGHT_LENGTH)} (${t.category?.label ?: "-"})"
        t.questionStatus == LedgerQuestionStatus.ANSWERED -> " → ${t.answer?.ellipsis(BOUGHT_LENGTH)}"
        t.questionStatus?.open == true -> " → ❔"
        else -> ""
    }

    /** 텔레그램 메시지 한도(4096자) 안에 들어가게 보여 줄 결제 수 */
    private const val MAX_LIST = 40
    private const val BOUGHT_LENGTH = 30
    private const val SHORT_TEXT_LENGTH = 48
    private const val RAW_BODY_LENGTH = 120
}
