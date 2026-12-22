package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.ledger.item.LedgerPaymentService
import com.nokchax.toy.common.ledger.item.PaymentItems

/** `/lg edit` 로 고칠 수 있는 것 */
enum class PaymentField(
    private val keywords: Set<String>,
    private val change: LedgerPaymentService.(chatId: Long, transactionId: Long, value: String) -> PaymentItems,
    val changed: (PaymentItems) -> String,
) {
    MERCHANT(
        setOf("가게", "사용처", "shop", "merchant"),
        { chatId, transactionId, value -> editPayment(chatId, transactionId, value, null) },
        { "가게를 고쳤다옹: ${it.payment.merchant}" },
    ),

    /** 값이 - 면 지운다 */
    PAYMENT_METHOD(
        setOf("수단", "결제수단", "pay", "method"),
        { chatId, transactionId, value -> editPayment(chatId, transactionId, null, if (value == "-") "" else value) },
        { edited -> edited.payment.paymentMethod?.let { "결제수단을 고쳤다옹: $it" } ?: "결제수단을 지웠다옹" },
    ),
    ;

    fun edit(paymentService: LedgerPaymentService, chatId: Long, transactionId: Long, value: String): PaymentItems = paymentService.change(chatId, transactionId, value)

    companion object {
        fun from(keyword: String): PaymentField? = entries.firstOrNull { keyword.lowercase() in it.keywords }
    }
}
