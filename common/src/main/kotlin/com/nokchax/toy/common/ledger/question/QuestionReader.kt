package com.nokchax.toy.common.ledger.question

import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestion
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.findOf
import org.springframework.stereotype.Component

/** 질문 하나를 결제 · 가게 · 고를 수 있는 최근 답과 함께 읽는다 */
@Component
class QuestionReader(
    private val questionRepository: LedgerQuestionRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val merchantRepository: LedgerMerchantRepository,
) {
    fun read(question: LedgerQuestion): QuestionView {
        val transaction = transactionOf(question)
        val merchant = merchantRepository.findOf(transaction)
        return QuestionView.of(question, transaction, merchant, choices = merchant?.let { recentAnswers(it.id) }.orEmpty())
    }

    fun transactionOf(question: LedgerQuestion): LedgerTransaction = transactionRepository.findById(question.transactionId).orElseThrow()

    fun recentAnswers(merchantId: Long): List<String> = questionRepository.findRecentAnswers(merchantId).distinct().take(MAX_CHOICES)

    companion object {
        private const val MAX_CHOICES = 3
    }
}
