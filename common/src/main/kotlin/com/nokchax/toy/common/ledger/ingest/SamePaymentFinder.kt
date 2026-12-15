package com.nokchax.toy.common.ledger.ingest

import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.ledger.parse.ParseResult
import com.nokchax.toy.common.ledger.parse.PaymentKind
import org.springframework.stereotype.Component
import java.time.Duration

@Component
class SamePaymentFinder(
    private val transactionRepository: LedgerTransactionRepository,
    private val rawMessageRepository: LedgerRawMessageRepository,
    private val reader: NotificationReader,
) {
    fun duplicateOf(raw: LedgerRawMessage, payment: ParseResult.Payment): LedgerTransaction? {
        if (payment.kind == PaymentKind.CANCEL) return null
        return transactionRepository.findAllByChatIdAndSourceAndPaidAtAndAmountAndCurrencyAndPaymentMethodOrderById(
            raw.chatId,
            LedgerTransactionSource.NOTIFICATION,
            payment.paidAt,
            payment.amount,
            payment.currency,
            payment.paymentMethod?.ellipsis(LedgerTransaction.PAYMENT_METHOD_LENGTH),
        ).firstOrNull { it.rawMessageId != raw.id && sameNotice(it, payment) }
    }

    private fun sameNotice(transaction: LedgerTransaction, payment: ParseResult.Payment): Boolean {
        val other = transaction.rawMessageId?.let { rawMessageRepository.findById(it).orElse(null) }?.let(reader::payment) ?: return true
        if (comparable(other.merchant) != comparable(payment.merchant)) return false
        val (mine, theirs) = payment.cumulative to other.cumulative
        return mine == null || theirs == null || mine.compareTo(theirs) == 0
    }

    fun sameFromOtherApp(raw: LedgerRawMessage, payment: ParseResult.Payment): LedgerTransaction? {
        if (payment.kind == PaymentKind.CANCEL) return null
        val merchant = comparable(payment.merchant)
        return candidates(raw, payment).firstOrNull { sameMerchantFromOtherApp(it, raw, merchant) }
    }

    private fun candidates(raw: LedgerRawMessage, payment: ParseResult.Payment): List<LedgerTransaction> = transactionRepository.findAllByChatIdAndPaidAtGreaterThanEqualAndPaidAtLessThan(
        raw.chatId,
        payment.paidAt.minus(SAME_PAYMENT_WINDOW),
        payment.paidAt.plus(SAME_PAYMENT_WINDOW),
    ).filter { it.mayBeSameAs(raw, payment) }

    private fun LedgerTransaction.mayBeSameAs(raw: LedgerRawMessage, payment: ParseResult.Payment): Boolean = source == LedgerTransactionSource.NOTIFICATION &&
        rawMessageId != raw.id &&
        !canceled &&
        amount.compareTo(payment.amount) == 0 &&
        currency == payment.currency &&
        (paymentMethod == null || payment.paymentMethod == null || paymentMethod == payment.paymentMethod.ellipsis(LedgerTransaction.PAYMENT_METHOD_LENGTH))

    private fun sameMerchantFromOtherApp(transaction: LedgerTransaction, raw: LedgerRawMessage, merchant: String): Boolean {
        val other = transaction.rawMessageId?.let { rawMessageRepository.findById(it).orElse(null) } ?: return false
        if (other.sender == raw.sender) return false
        val otherMerchant = reader.payment(other)?.merchant?.let(::comparable) ?: return false
        return merchant.isNotEmpty() && otherMerchant.isNotEmpty() && (merchant.contains(otherMerchant) || otherMerchant.contains(merchant))
    }

    private fun comparable(merchant: String): String = merchant.replace(SPACES, "").lowercase()

    companion object {
        val SAME_PAYMENT_WINDOW: Duration = Duration.ofMinutes(10)
        private val SPACES = Regex("\\s+")
    }
}
