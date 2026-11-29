package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.bot.command.buttons
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.ledger.QuestionView
import java.math.BigDecimal
import java.text.DecimalFormat
import java.time.format.DateTimeFormatter

object LedgerFormats {
    private val TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm")

    /** 버튼 글자 수 (텔레그램 버튼은 길면 잘린다) */
    private const val CHOICE_LENGTH = 24

    fun BigDecimal.money(currency: String): String = DecimalFormat("#,##0.##").format(this) + if (currency == "KRW") "원" else " $currency"

    fun payment(q: QuestionView): String = "${q.merchant} ${q.amount.money(q.currency)}"

    fun question(q: QuestionView): String = buildString {
        appendLine("💳 ${payment(q)}")
        append(q.paidAt.format(TIME))
        q.paymentMethod?.let { append(" · $it") }
        appendLine()
        appendLine()
        append("뭘 샀는지 이 메시지에 답장해줘라옹 (예: 아아랑 샌드위치, 아아는 동료꺼)")
    }

    /** 최근 답 (한 줄에 하나) · 건너뛰기 · 이 가게는 안 묻기 */
    fun questionButtons(q: QuestionView): List<List<Button>> = buttons(
        *q.choices.mapIndexed { i, choice -> listOf(Button("↩️ ${choice.ellipsis(CHOICE_LENGTH)}", "/lg pick ${q.id} ${i + 1}")) }.toTypedArray(),
        listOf(Button("⏭ 건너뛰기", "/lg skip ${q.id}"), Button("🔕 이 가게는 안 묻기", "/lg never ${q.id}")),
    )

    /** 답한 뒤 질문 메시지를 이렇게 바꾼다 */
    fun closed(q: QuestionView): String = when (q.status) {
        LedgerQuestionStatus.ANSWERED -> "✅ ${payment(q)}\n→ ${q.answer}"
        LedgerQuestionStatus.SKIPPED -> "⏭ ${payment(q)} (건너뜀)"
        LedgerQuestionStatus.CANCELED -> "↩️ ${payment(q)} (결제 취소)"
        else -> question(q)
    }

    fun openList(questions: List<QuestionView>): String = buildString {
        if (questions.isEmpty()) {
            append("답을 기다리는 질문이 없다옹")
            return@buildString
        }
        append("🧾 답을 기다리는 결제 ${questions.size}건")
        questions.forEach { append("\n#${it.id} ${it.paidAt.format(TIME)} ${payment(it)}") }
        append("\n\n질문 메시지에 답장하면 그 결제에 기록한다옹")
    }
}
