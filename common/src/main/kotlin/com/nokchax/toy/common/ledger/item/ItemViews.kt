package com.nokchax.toy.common.ledger.item

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerItem
import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import java.math.BigDecimal
import java.time.ZonedDateTime

data class InterpretTask(
    val questionId: Long,
    val transactionId: Long,
    val chatId: Long,
    val telegramMessageId: Int?,
    val payment: PaymentInfo,
    val answer: String,
)

data class PaymentInfo(
    val merchant: String,
    val amount: BigDecimal,
    val currency: String,
    val paidAt: ZonedDateTime,
    val paymentMethod: String?,
) {
    companion object {
        fun of(transaction: LedgerTransaction, merchant: LedgerMerchant?) = PaymentInfo(
            merchant = merchant?.displayName ?: LedgerMerchant.UNKNOWN_NAME,
            amount = transaction.amount,
            currency = transaction.currency,
            paidAt = transaction.paidAt,
            paymentMethod = transaction.paymentMethod,
        )
    }
}

data class NewItem(
    val name: String,
    val quantity: Int,
    val amount: BigDecimal?,
    val category: Category,
    val memo: String?,
) {
    companion object {
        fun of(item: LedgerItem) = NewItem(item.name, item.quantity, item.amount, item.category, item.memo)
    }
}

data class ItemView(
    val name: String,
    val quantity: Int,
    val amount: BigDecimal?,
    val category: Category,
    val memo: String?,
) {
    companion object {
        fun of(item: LedgerItem) = ItemView(item.name, item.quantity, item.amount, item.category, item.memo)
    }
}

data class PaymentItems(
    val transactionId: Long,
    val payment: PaymentInfo,
    val answer: String,
    val category: Category?,
    val items: List<ItemView>,
    val canceledAt: ZonedDateTime?,
    val rawMessageId: Long?,
    val tags: List<String>,
)

data class ManualResult(
    val transactionId: Long,
    val merchant: String,
    val amount: BigDecimal,
    val items: List<ItemView>,
    val tags: List<String>,
)

data class DeletedPayment(
    val payment: PaymentItems,
    val rawMessageId: Long?,
)
