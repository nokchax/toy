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
    /**
     * 같은 결제를 알리는 다른 알림: 문자와 카드사 앱이 둘 다 알리거나, 결제 내용을 옮긴 다른 앱 알림.
     * 시각(분) · 금액 · 통화 · 결제수단이 같으면 가맹점 이름이 달라도 같은 결제로 본다.
     * 같은 카드로 같은 분에 같은 금액을 두 번 결제하면 하나로 합쳐지는 한계가 있다 (드물다).
     */
    fun duplicateOf(raw: LedgerRawMessage, payment: ParseResult.Payment): LedgerTransaction? {
        if (payment.kind == PaymentKind.CANCEL) return null
        return transactionRepository.findFirstByChatIdAndSourceAndPaidAtAndAmountAndCurrencyAndPaymentMethod(
            raw.chatId,
            LedgerTransactionSource.NOTIFICATION,
            payment.paidAt,
            payment.amount,
            payment.currency,
            payment.paymentMethod?.ellipsis(LedgerTransaction.PAYMENT_METHOD_LENGTH),
        )?.takeIf { it.rawMessageId != raw.id }
    }

    /**
     * 결제수단 없이 오는 페이 앱 알림(삼성페이 "₩4,000 결제 완료 / 순김밥")과 카드 문자가 같은 결제를 알릴 때.
     * 페이 앱 알림은 시각이 받은 시각(초 단위)이고 결제수단이 없어 duplicateOf 로는 못 찾는다.
     * 보낸 앱이 다르고, 둘 중 하나는 결제수단이 없고, 금액 · 통화 · 가맹점(띄어쓰기 · 대소문자 무시, 한쪽이 다른 쪽을 포함)이 같고,
     * 시각이 [SAME_PAYMENT_WINDOW] 안이면 같은 결제로 본다. 먼저 온 것이 남고, 나중 것은 결제수단만 채운다.
     */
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
        (paymentMethod == null || payment.paymentMethod == null)

    private fun sameMerchantFromOtherApp(transaction: LedgerTransaction, raw: LedgerRawMessage, merchant: String): Boolean {
        val other = transaction.rawMessageId?.let { rawMessageRepository.findById(it).orElse(null) } ?: return false
        if (other.sender == raw.sender) return false
        val otherMerchant = reader.payment(other)?.merchant?.let(::comparable) ?: return false
        return merchant.isNotEmpty() && otherMerchant.isNotEmpty() && (merchant.contains(otherMerchant) || otherMerchant.contains(merchant))
    }

    private fun comparable(merchant: String): String = merchant.replace(SPACES, "").lowercase()

    companion object {
        /** 페이 앱 알림과 카드 문자가 같은 결제일 때 시각 차이 (문자가 몇 분 늦게 오기도 한다) */
        val SAME_PAYMENT_WINDOW: Duration = Duration.ofMinutes(10)
        private val SPACES = Regex("\\s+")
    }
}
