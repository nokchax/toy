package com.nokchax.toy.common.ledger.ingest

import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.ledger.order.LedgerOrderService
import com.nokchax.toy.common.ledger.parse.ParseResult
import com.nokchax.toy.common.ledger.parse.PaymentKind
import com.nokchax.toy.common.ledger.question.LedgerQuestionService
import com.nokchax.toy.common.ledger.tag.LedgerTagService
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.Clock
import java.time.ZonedDateTime

@Component
class PaymentRecorder(
    private val rawMessageRepository: LedgerRawMessageRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val questionService: LedgerQuestionService,
    private val orderService: LedgerOrderService,
    private val tagService: LedgerTagService,
    private val reader: NotificationReader,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}

    /** 출금 알림은 받는 쪽을 출금 기록 상대로 정했을 때만 결제로 넣는다 (LedgerWithdrawalService) */
    fun recordsWithdrawals(chatId: Long, counterparty: String): Boolean = merchantRepository.findByChatIdAndRawName(chatId, counterparty.ellipsis(LedgerMerchant.RAW_NAME_LENGTH))?.recordWithdrawals == true

    fun record(raw: LedgerRawMessage, payment: ParseResult.Payment) {
        val merchant = merchantOf(raw.chatId, payment.merchant)
        if (payment.kind == PaymentKind.CANCEL) return cancel(raw, merchant, payment)
        save(raw, merchant, payment, payment.amount)
    }

    /**
     * 취소: 같은 가맹점 · 금액의 60일 안 원거래를 찾아 취소 시각을 찍는다. 못 찾으면 음수 금액으로 넣는다.
     * 주문내역으로 거래처를 바꾼 결제(네이버페이 → 판매처)도 찾도록, 원거래 알림 원문의 가맹점과도 비교한다.
     */
    private fun cancel(raw: LedgerRawMessage, merchant: LedgerMerchant, payment: ParseResult.Payment) {
        val original = cancelTarget(raw, merchant, payment) ?: return saveUnmatchedCancel(raw, merchant, payment)
        original.cancel(payment.paidAt)
        questionService.cancelFor(original.id)
        log.info { "결제 #${original.id} 를 취소로 표시" }
    }

    private fun cancelTarget(raw: LedgerRawMessage, merchant: LedgerMerchant, payment: ParseResult.Payment): LedgerTransaction? = transactionRepository.findCancelTargets(
        raw.chatId,
        payment.amount,
        payment.currency,
        payment.paidAt.minusDays(CANCEL_LOOKBACK_DAYS),
        payment.paidAt,
    ).firstOrNull { it.merchantId == merchant.id || notifiedMerchant(it) == merchant.rawName }

    /** 결제 알림 원문에 적혀 있던 가맹점 (거래처를 바꾸기 전 이름). 직접 넣은 결제면 null */
    private fun notifiedMerchant(transaction: LedgerTransaction): String? {
        val raw = transaction.rawMessageId?.let { rawMessageRepository.findById(it).orElse(null) } ?: return null
        return reader.payment(raw)?.merchant?.ellipsis(LedgerMerchant.RAW_NAME_LENGTH)
    }

    private fun saveUnmatchedCancel(raw: LedgerRawMessage, merchant: LedgerMerchant, payment: ParseResult.Payment) {
        log.info { "취소할 원거래를 못 찾아 음수 금액으로 넣음" }
        save(raw, merchant, payment, payment.amount.negate())
    }

    /** 결제를 만들고, 물어볼 가맹점이면 질문도 만든다 */
    private fun save(raw: LedgerRawMessage, merchant: LedgerMerchant, payment: ParseResult.Payment, amount: BigDecimal) {
        if (transactionRepository.findByRawMessageId(raw.id) != null) return
        val transaction = transactionRepository.save(newTransaction(raw, merchant, payment, amount))
        // 이 가게의 분류를 기억하고 있으면 처음부터 그 분류로 (답하면 답 기준으로 다시 정한다)
        merchant.category?.let { transaction.categorize(it) }
        orderService.scheduleFor(transaction)
        tagService.autoTag(transaction)
        questionService.createFor(transaction, merchant, ZonedDateTime.now(clock))
    }

    private fun newTransaction(raw: LedgerRawMessage, merchant: LedgerMerchant, payment: ParseResult.Payment, amount: BigDecimal) = LedgerTransaction(
        chatId = raw.chatId,
        rawMessageId = raw.id,
        merchantId = merchant.id,
        source = LedgerTransactionSource.NOTIFICATION,
        paidAt = payment.paidAt,
        amount = amount,
        currency = payment.currency,
        paymentMethod = payment.paymentMethod?.ellipsis(LedgerTransaction.PAYMENT_METHOD_LENGTH),
        installmentMonths = payment.installmentMonths,
    )

    private fun merchantOf(chatId: Long, name: String): LedgerMerchant {
        val rawName = name.ellipsis(LedgerMerchant.RAW_NAME_LENGTH)
        return merchantRepository.findByChatIdAndRawName(chatId, rawName)
            ?: merchantRepository.save(LedgerMerchant(chatId, rawName, rawName.ellipsis(LedgerMerchant.DISPLAY_NAME_LENGTH)))
    }

    companion object {
        private const val CANCEL_LOOKBACK_DAYS = 60L
    }
}
