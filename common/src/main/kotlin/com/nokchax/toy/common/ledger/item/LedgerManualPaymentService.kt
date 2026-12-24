package com.nokchax.toy.common.ledger.item

import com.nokchax.toy.common.domain.ledger.LedgerItemSource
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.domain.ledger.findOrCreate
import com.nokchax.toy.common.function.trimToNull
import com.nokchax.toy.common.ledger.tag.LedgerTagService
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.ZonedDateTime

/** 알림 없이 사람이 직접 적은 결제 */
@Service
class LedgerManualPaymentService(
    private val transactionRepository: LedgerTransactionRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val tagService: LedgerTagService,
    private val writer: LedgerItemWriter,
) {
    private val log = KotlinLogging.logger {}

    @Transactional
    fun create(chatId: Long, merchantName: String, amount: BigDecimal, items: List<NewItem>, now: ZonedDateTime): ManualResult {
        val merchant = merchantRepository.findOrCreate(chatId, merchantName.trimToNull() ?: MANUAL_MERCHANT)
        val transaction = transactionRepository.save(manualTransaction(chatId, merchant.id, amount, now))
        val saved = writer.replace(transaction, items, LedgerItemSource.MANUAL)
        val tags = tagService.autoTag(transaction)
        log.paymentChanged(transaction) { "수동 결제 만듦 (품목 ${saved.size}개)" }
        return ManualResult(transaction.id, merchant.displayName, amount, saved, tags)
    }

    private fun manualTransaction(chatId: Long, merchantId: Long, amount: BigDecimal, now: ZonedDateTime) = LedgerTransaction(
        chatId = chatId,
        rawMessageId = null,
        merchantId = merchantId,
        source = LedgerTransactionSource.MANUAL,
        paidAt = now,
        amount = amount,
        currency = LedgerTransaction.KRW,
        paymentMethod = null,
        installmentMonths = 0,
    )

    companion object {
        private const val MANUAL_MERCHANT = "수동 입력"
    }
}
