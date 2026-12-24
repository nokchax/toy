package com.nokchax.toy.common.ledger.question

import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerQuestion
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.getInChat
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.ledger.order.LedgerOrderProperties
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.ZonedDateTime

/** 결제마다 묻는 질문을 만들고 · 닫고 · 다시 묻고, 보낸 상태를 남긴다 */
@Service
class LedgerQuestionService(
    private val questionRepository: LedgerQuestionRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val orderProperties: LedgerOrderProperties,
    private val reader: QuestionReader,
) {
    private val log = KotlinLogging.logger {}

    fun createFor(transaction: LedgerTransaction, merchant: LedgerMerchant, now: ZonedDateTime) {
        if (!merchant.asks || !transaction.spending) return
        if (questionRepository.findByTransactionId(transaction.id) != null) return
        questionRepository.save(LedgerQuestion(transaction.chatId, transaction.id, now.plus(orderProperties.questionDelay)))
    }

    fun cancelFor(transactionId: Long) {
        questionRepository.findByTransactionId(transactionId)?.takeIf { it.open }?.cancel()
    }

    @Transactional
    fun reask(chatId: Long, transactionId: Long, now: ZonedDateTime): QuestionView {
        val transaction = transactionRepository.getInChat(chatId, transactionId)
        if (transaction.canceled) botError("취소된 결제는 다시 묻지 않는다옹: #$transactionId")
        val question = questionRepository.findByTransactionId(transactionId)
        if (question?.open == true) botError("이미 ${question.status.label} 질문이다옹")
        val reopened = question?.apply { reopen(now) } ?: questionRepository.save(LedgerQuestion(chatId, transactionId, now))
        withLogFields(LogFields.TRANSACTION_ID to transactionId, LogFields.QUESTION_ID to reopened.id) { log.info { "다시 묻기로 함" } }
        return reader.read(reopened)
    }

    @Transactional(readOnly = true)
    fun due(now: ZonedDateTime): List<QuestionView> = questionRepository.findTop20ByStatusAndAskAtLessThanEqualOrderByAskAt(LedgerQuestionStatus.WAITING, now).map { reader.read(it) }

    @Transactional
    fun markAsked(questionId: Long, messageId: Int, now: ZonedDateTime) {
        question(questionId).markAsked(messageId, now)
    }

    @Transactional
    fun attachMessage(questionId: Long, messageId: Int) {
        question(questionId).attachMessage(messageId)
    }

    @Transactional
    fun retryLater(questionId: Long, now: ZonedDateTime, delay: Duration) {
        question(questionId).retryAt(now.plus(delay))
    }

    /** 보내는 사이 닫힌 질문은 그대로 둔다 */
    @Transactional
    fun giveUp(questionId: Long) {
        question(questionId).takeIf { it.open }?.skip()
    }

    private fun question(id: Long): LedgerQuestion = questionRepository.findById(id).orElseThrow()
}
