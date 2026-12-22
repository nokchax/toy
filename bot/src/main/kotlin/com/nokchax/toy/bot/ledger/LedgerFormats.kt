package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.bot.command.buttons
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.ledger.item.DeletedPayment
import com.nokchax.toy.common.ledger.item.ItemView
import com.nokchax.toy.common.ledger.item.ManualResult
import com.nokchax.toy.common.ledger.item.PaymentInfo
import com.nokchax.toy.common.ledger.item.PaymentItems
import com.nokchax.toy.common.ledger.query.RawMessageView
import com.nokchax.toy.common.ledger.query.TransactionView
import com.nokchax.toy.common.ledger.question.QuestionView
import com.nokchax.toy.common.ledger.withdrawal.WithdrawalTarget
import java.math.BigDecimal
import java.text.DecimalFormat
import java.time.format.DateTimeFormatter

object LedgerFormats {
    internal val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

    fun BigDecimal.money(currency: String): String = DecimalFormat("#,##0.##").format(this) + if (currency == "KRW") "원" else " $currency"

    fun withKrw(amount: BigDecimal, currency: String, amountKrw: BigDecimal?): String = amount.money(currency) + (amountKrw?.takeIf { currency != "KRW" }?.let { " (≈${it.money("KRW")})" } ?: "")

    fun payment(q: QuestionView): String = "${q.merchant} ${q.amount.money(q.currency)}"

    fun question(q: QuestionView): String = buildString {
        appendLine("💳 ${payment(q)}")
        append(q.paidAt.format(TIME))
        q.paymentMethod?.let { append(" · $it") }
        appendLine()
        appendLine()
        append("뭘 샀는지 이 메시지에 답장해줘라옹 (예: 아아랑 샌드위치, 아아는 동료꺼)")
    }

    fun questionButtons(q: QuestionView): List<List<Button>> = buttons(
        *q.choices.mapIndexed { i, choice -> listOf(Button("↩️ ${choice.ellipsis(CHOICE_LENGTH)}", "/lg pick ${q.id} ${i + 1}")) }.toTypedArray(),
        listOf(Button("⏭ 건너뛰기", "/lg skip ${q.id}"), Button("🔕 이 가게는 안 묻기", "/lg never ${q.id}")),
        listOf(Button("🗑 결제 아님 (삭제)", "/lg del ${q.transactionId}")),
    )

    fun closedButtons(q: QuestionView): List<List<Button>> = when (q.status) {
        LedgerQuestionStatus.ANSWERED, LedgerQuestionStatus.SKIPPED -> itemButtons(q.transactionId)
        else -> emptyList()
    }

    fun closed(q: QuestionView): String = when (q.status) {
        LedgerQuestionStatus.ANSWERED -> "✅ ${payment(q)}\n→ ${q.answer}"
        LedgerQuestionStatus.SKIPPED -> "⏭ ${payment(q)} (건너뜀)"
        LedgerQuestionStatus.CANCELED -> "↩️ ${payment(q)} (결제 취소)"
        else -> question(q)
    }

    fun interpreted(payment: PaymentInfo, answer: String, items: List<ItemView>): String = buildString {
        append("✅ ${payment.merchant} ${payment.amount.money(payment.currency)}")
        if (items.isEmpty()) append("\n→ $answer") else items.forEach { append("\n${item(it)}") }
    }

    fun paymentItems(p: PaymentItems): String = buildString {
        append(interpreted(p.payment, p.answer, p.items))
        if (p.items.isEmpty()) p.category?.let { append(" (${it.label})") }
        if (p.tags.isNotEmpty()) append("\n${LedgerTagFormats.labels(p.tags).trim()}")
    }

    fun filledFromHistory(p: PaymentItems): String = "${paymentItems(p)}\n\n🔁 같은 가게에서 같은 금액으로 늘 사던 걸로 채웠다옹. 틀렸으면 이 메시지에 답장해서 고쳐줘라옹"

    fun itemButtons(transactionId: Long): List<List<Button>> = buttons(listOf(Button("🏷 분류 바꾸기", "/lg recat $transactionId"), Button("🗑 삭제", "/lg del $transactionId")))

    fun deleteConfirm(p: PaymentItems): String = "${paymentItems(p)}\n\n🗑 이 결제를 아예 지울까옹? 목록 · 합계 어디에도 안 남는다옹\n" +
        if (p.rawMessageId != null) "(알림 원문은 남아서 되돌릴 수 있다옹)" else "(직접 적은 결제라 지우면 되돌릴 수 없다옹)"

    fun deleteConfirmButtons(transactionId: Long): List<List<Button>> = buttons(
        listOf(Button("🗑 지우기", "/lg delok $transactionId"), Button("↩️ 그대로", "/lg items $transactionId")),
    )

    fun deleted(d: DeletedPayment): String = "🗑 지웠다옹\n${paymentItems(d.payment)}"

    fun deletedButtons(d: DeletedPayment): List<List<Button>> = d.rawMessageId?.let { buttons(listOf(Button("↩️ 되돌리기", "/lg undel $it"))) } ?: emptyList()

    fun manual(result: ManualResult): String = buildString {
        append("${result.merchant} ${result.amount.money("KRW")}")
        result.items.forEach { append("\n${item(it)}") }
        if (result.tags.isNotEmpty()) append("\n${LedgerTagFormats.labels(result.tags).trim()} 태그를 붙였다옹")
    }

    fun canceledButtons(transactionId: Long): List<List<Button>> = buttons(listOf(Button("↩️ 취소 되돌리기", "/lg uncancel $transactionId")))

    private fun item(item: ItemView): String = buildString {
        append("→ ${item.name}")
        if (item.quantity > 1) append(" ×${item.quantity}")
        item.amount?.let { append(" ${it.money("KRW")}") }
        append(" (${item.category.label})")
        item.memo?.let { append(" · $it") }
    }

    private const val CHOICE_LENGTH = 24
}
