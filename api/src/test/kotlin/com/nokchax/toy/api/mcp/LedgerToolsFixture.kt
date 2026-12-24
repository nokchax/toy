package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerCategoryRepository
import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestion
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.ledger.LedgerCleaner
import com.nokchax.toy.common.ledger.category.resetTestCategories
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.ZonedDateTime

/** 가계부 MCP 도구 테스트가 함께 쓰는 준비 */
@Component
class LedgerToolsFixture(
    private val ledgerCleaner: LedgerCleaner,
    private val categoryRepository: LedgerCategoryRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val questionRepository: LedgerQuestionRepository,
) {
    fun reset() {
        ledgerCleaner.clear()
        categoryRepository.resetTestCategories(CHAT_ID)
    }

    fun merchant(name: String, remembered: Category? = null): LedgerMerchant {
        val merchant = LedgerMerchant(CHAT_ID, name, name)
        remembered?.let { merchant.remember(it) }
        return merchantRepository.save(merchant)
    }

    /** 맥스 스토어에서 쓴 18,100원 */
    fun payment(category: Category? = null): LedgerTransaction {
        val payment = LedgerTransaction(CHAT_ID, null, merchant("맥스 스토어").id, LedgerTransactionSource.MANUAL, ZonedDateTime.now(), BigDecimal("18100"), "KRW", null, 0)
        category?.let { payment.categorize(it) }
        return transactionRepository.save(payment)
    }

    fun question(payment: LedgerTransaction): LedgerQuestion = questionRepository.save(LedgerQuestion(CHAT_ID, payment.id, ZonedDateTime.now()))

    companion object {
        const val CHAT_ID = 100L
    }
}
