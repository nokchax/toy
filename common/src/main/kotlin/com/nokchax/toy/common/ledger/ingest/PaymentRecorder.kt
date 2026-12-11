package com.nokchax.toy.common.ledger.ingest

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.domain.ledger.findOrCreate
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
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
    private val categoryService: LedgerCategoryService,
    private val reader: NotificationReader,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}

    fun recordsWithdrawals(chatId: Long, counterparty: String): Boolean = merchantRepository.findByChatIdAndRawName(chatId, counterparty.ellipsis(LedgerMerchant.RAW_NAME_LENGTH))?.recordWithdrawals == true

    fun record(raw: LedgerRawMessage, payment: ParseResult.Payment) {
        val merchant = merchantRepository.findOrCreate(raw.chatId, payment.merchant)
        if (payment.kind == PaymentKind.CANCEL) return cancel(raw, merchant, payment)
        save(raw, merchant, payment, payment.recordedAmount)
    }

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

    private fun notifiedMerchant(transaction: LedgerTransaction): String? {
        val raw = transaction.rawMessageId?.let { rawMessageRepository.findById(it).orElse(null) } ?: return null
        return reader.payment(raw)?.merchant?.ellipsis(LedgerMerchant.RAW_NAME_LENGTH)
    }

    private fun saveUnmatchedCancel(raw: LedgerRawMessage, merchant: LedgerMerchant, payment: ParseResult.Payment) {
        log.info { "취소할 원거래를 못 찾아 음수 금액으로 넣음" }
        save(raw, merchant, payment, payment.amount.negate())
    }

    private fun save(raw: LedgerRawMessage, merchant: LedgerMerchant, payment: ParseResult.Payment, amount: BigDecimal) {
        if (transactionRepository.findByRawMessageId(raw.id) != null) return
        val transaction = transactionRepository.save(newTransaction(raw, merchant, payment, amount))
        (merchant.category ?: templateCategory(raw, payment))?.let { transaction.categorize(it) }
        orderService.scheduleFor(transaction)
        tagService.autoTag(transaction)
        questionService.createFor(transaction, merchant, ZonedDateTime.now(clock))
    }

    private fun templateCategory(raw: LedgerRawMessage, payment: ParseResult.Payment): Category? = payment.category?.let { categoryService.resolve(raw.chatId, it.label) }?.takeIf { it != Category.UNKNOWN }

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
        refund = payment.refund,
    )

    companion object {
        private const val CANCEL_LOOKBACK_DAYS = 60L
    }
}
