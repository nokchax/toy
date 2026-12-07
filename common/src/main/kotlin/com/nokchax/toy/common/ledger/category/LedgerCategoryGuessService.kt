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

/**
 * 처음 보는 가게의 결제를 아무도 분류하지 않았을 때 (건너뜀 · 안 묻는 가게) 가게 이름으로 분류를 추정해 채운다.
 * 추정(LLM)은 bot 이 하고 여기는 대상 고르기와 저장만 한다. 가게마다 한 번만 추정하고, 정한 분류는 가게에 기억한다.
 */
@Service
class LedgerCategoryGuessService(
    private val merchantRepository: LedgerMerchantRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val categoryService: LedgerCategoryService,
) {
    private val log = KotlinLogging.logger {}

    @Transactional(readOnly = true)
    fun pending(limit: Int = BATCH): List<GuessTask> = merchantRepository.findGuessTargets(Limit.of(limit)).map { GuessTask(it.id, it.chatId, it.displayName) }

    /**
     * 추정 결과 저장. label 이 null 이거나 목록에서 "기타" 로 맞춰지면 정하지 못한 것으로 보고 결제는 그대로 둔다 (다시 추정하지 않는다).
     * 정했으면 가게에 기억하고 그 가게의 분류 없는 결제를 모두 그 분류로 채운다. 채운 결제 수
     */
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

/** 분류를 추정할 가게 하나 */
data class GuessTask(
    val merchantId: Long,
    val chatId: Long,
    val merchant: String,
)
