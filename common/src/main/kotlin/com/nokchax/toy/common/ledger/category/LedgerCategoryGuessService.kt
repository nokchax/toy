package com.nokchax.toy.common.ledger.category

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.data.domain.Limit
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.ZonedDateTime

@Service
class LedgerCategoryGuessService(
    private val merchantRepository: LedgerMerchantRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val categoryService: LedgerCategoryService,
) {
    private val log = KotlinLogging.logger {}

    @Transactional(readOnly = true)
    fun pending(limit: Int = BATCH): List<GuessTask> = merchantRepository.findGuessTargets(Limit.of(limit)).map { GuessTask(it.id, it.chatId, it.displayName) }

    @Transactional
    fun save(merchantId: Long, label: String?, now: ZonedDateTime): Int {
        val merchant = merchantRepository.findById(merchantId).orElseThrow()
        merchant.guessed(now)
        val category = label?.let { categoryService.resolve(merchant.chatId, it) }?.takeIf { it != Category.UNKNOWN }
        if (category == null) {
            log.info { "가게 ${merchant.displayName} 분류를 이름으로 정하지 못함 (추정: ${label ?: "없음"})" }
            return 0
        }
        merchant.remember(category)
        val payments = transactionRepository.findAllByMerchantIdAndCategoryMajorIsNullAndCanceledAtIsNull(merchant.id)
        payments.forEach { payment ->
            payment.categorize(category)
            withLogFields(LogFields.TRANSACTION_ID to payment.id) { log.info { "가게 이름으로 분류 추정: ${merchant.displayName} → ${category.label}" } }
        }
        return payments.size
    }

    companion object {
        private const val BATCH = 10
    }
}

data class GuessTask(
    val merchantId: Long,
    val chatId: Long,
    val merchant: String,
)
