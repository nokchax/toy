package com.nokchax.toy.common.ledger.question

import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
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
import java.math.BigDecimal
import java.time.Duration
import java.time.ZonedDateTime

@Service
class LedgerQuestionService(
    private val questionRepository: LedgerQuestionRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val orderProperties: LedgerOrderProperties,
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

    @Transactional(readOnly = true)
    fun due(now: ZonedDateTime): List<QuestionView> = questionRepository.findTop20ByStatusAndAskAtLessThanEqualOrderByAskAt(LedgerQuestionStatus.WAITING, now).map { view(it) }

    @Transactional
    fun markAsked(questionId: Long, messageId: Int, now: ZonedDateTime) {
        questionRepository.findById(questionId).orElseThrow().markAsked(messageId, now)
    }

    @Transactional
    fun retryLater(questionId: Long, now: ZonedDateTime, delay: Duration) {
        questionRepository.findById(questionId).orElseThrow().retryAt(now.plus(delay))
    }

    @Transactional
    fun giveUp(questionId: Long) {
        questionRepository.findById(questionId).orElseThrow().skip()
    }

    @Transactional
    fun answer(chatId: Long, replyToMessageId: Int?, text: String, now: ZonedDateTime): QuestionView? {
        val question = findTarget(chatId, replyToMessageId) ?: return null
        question.answer(text.trim(), now)
        return view(question)
    }

    @Transactional(readOnly = true)
    fun target(chatId: Long, replyToMessageId: Int?): QuestionView? = findTarget(chatId, replyToMessageId)?.let { view(it) }

    @Transactional
    fun answerQuestion(chatId: Long, questionId: Long, text: String, now: ZonedDateTime): QuestionView {
        val question = openQuestion(chatId, questionId)
        question.answer(text.trim(), now)
        return view(question)
    }

    @Transactional(readOnly = true)
    fun byTransaction(chatId: Long, transactionId: Long): QuestionView? = questionRepository.findByTransactionId(transactionId)?.takeIf { it.chatId == chatId }?.let { view(it) }

    @Transactional(readOnly = true)
    fun byMessage(chatId: Long, messageId: Int): QuestionView? = questionRepository.findByChatIdAndTelegramMessageId(chatId, messageId)?.let { view(it) }

    @Transactional(readOnly = true)
    fun answeredByMessage(chatId: Long, messageId: Int): QuestionView? = questionRepository.findByChatIdAndTelegramMessageId(chatId, messageId)
        ?.takeIf { it.status == LedgerQuestionStatus.ANSWERED }
        ?.let { view(it) }

    @Transactional
    fun attachMessage(questionId: Long, messageId: Int) {
        questionRepository.findById(questionId).orElseThrow().attachMessage(messageId)
    }

    private fun findTarget(chatId: Long, replyToMessageId: Int?): LedgerQuestion? {
        val question = replyToMessageId?.let { questionRepository.findByChatIdAndTelegramMessageId(chatId, it) }
            ?: questionRepository.findFirstByChatIdAndStatusOrderByAskedAtDesc(chatId, LedgerQuestionStatus.ASKED)
            ?: return null
        return question.requireOpen()
    }

    @Transactional
    fun reask(chatId: Long, transactionId: Long, now: ZonedDateTime): QuestionView {
        val transaction = transactionRepository.getInChat(chatId, transactionId)
        if (transaction.canceled) botError("취소된 결제는 다시 묻지 않는다옹: #$transactionId")
        val question = questionRepository.findByTransactionId(transactionId)
        if (question != null && question.open) botError("이미 ${question.status.label} 질문이다옹")
        val reopened = question?.apply { reopen(now) } ?: questionRepository.save(LedgerQuestion(chatId, transactionId, now))
        withLogFields(LogFields.TRANSACTION_ID to transactionId, LogFields.QUESTION_ID to reopened.id) { log.info { "다시 묻기로 함" } }
        return view(reopened)
    }

    @Transactional
    fun pick(chatId: Long, questionId: Long, index: Int, now: ZonedDateTime): QuestionView {
        val question = openQuestion(chatId, questionId)
        val merchantId = transactionRepository.findById(question.transactionId).orElseThrow().merchantId
        val answer = merchantId?.let { recentAnswers(it) }?.getOrNull(index - 1) ?: botError("그 선택지는 이제 없다옹. 글로 답해줘라옹")

        question.answer(answer, now)
        return view(question)
    }

    @Transactional
    fun skip(chatId: Long, questionId: Long): QuestionView {
        val question = openQuestion(chatId, questionId)
        question.skip()
        return view(question)
    }

    @Transactional
    fun neverAsk(chatId: Long, questionId: Long): QuestionView {
        val question = openQuestion(chatId, questionId)
        transactionRepository.findById(question.transactionId).orElseThrow().merchantId
            ?.let { merchantRepository.findById(it).orElseThrow().neverAsk() }
        question.skip()
        return view(question)
    }

    @Transactional(readOnly = true)
    fun questions(chatId: Long, status: LedgerQuestionStatus? = null): List<QuestionView> {
        val questions = status?.let { questionRepository.findTop100ByChatIdAndStatusOrderByIdDesc(chatId, it) } ?: questionRepository.findTop100ByChatIdOrderByIdDesc(chatId)
        return questions.map { view(it) }
    }

    @Transactional(readOnly = true)
    fun openQuestions(chatId: Long): List<QuestionView> = questionRepository.findTop20ByChatIdAndStatusInOrderByAskAtDesc(chatId, OPEN).map { view(it) }

    private fun openQuestion(chatId: Long, questionId: Long): LedgerQuestion {
        val question = questionRepository.findById(questionId).orElse(null)?.takeIf { it.chatId == chatId } ?: botError("${questionId}번 질문이 없다옹")
        return question.requireOpen()
    }

    private fun LedgerQuestion.requireOpen(): LedgerQuestion = takeIf { it.open } ?: botError("이미 ${status.label} 질문이다옹")

    private fun recentAnswers(merchantId: Long): List<String> = questionRepository.findRecentAnswers(merchantId).distinct().take(MAX_CHOICES)

    private fun view(question: LedgerQuestion): QuestionView {
        val transaction = transactionRepository.findById(question.transactionId).orElseThrow()
        val merchant = transaction.merchantId?.let { merchantRepository.findById(it).orElse(null) }
        return QuestionView(
            id = question.id,
            transactionId = question.transactionId,
            chatId = question.chatId,
            telegramMessageId = question.telegramMessageId,
            status = question.status,
            merchant = merchant?.displayName ?: LedgerMerchant.UNKNOWN_NAME,
            amount = transaction.amount,
            currency = transaction.currency,
            paidAt = transaction.paidAt,
            paymentMethod = transaction.paymentMethod,
            choices = merchant?.let { recentAnswers(it.id) } ?: emptyList(),
            answer = question.answerText,
        )
    }

    companion object {
        private val OPEN = LedgerQuestionStatus.entries.filter { it.open }

        const val MAX_CHOICES = 3
    }
}

data class QuestionView(
    val id: Long,
    val transactionId: Long,
    val chatId: Long,
    val telegramMessageId: Int?,
    val status: LedgerQuestionStatus,
    val merchant: String,
    val amount: BigDecimal,
    val currency: String,
    val paidAt: ZonedDateTime,
    val paymentMethod: String?,
    val choices: List<String>,
    val answer: String?,
)
