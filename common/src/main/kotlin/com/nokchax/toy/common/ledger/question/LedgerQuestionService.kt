package com.nokchax.toy.common.ledger.question

import com.nokchax.toy.common.domain.ledger.LedgerAskPolicy
import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestion
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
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

/**
 * 결제마다 "무엇을 샀는지" 묻는 질문.
 * 질문은 결제가 생길 때 만들고(LedgerIngestService), 보내기 · 답 받기는 bot 이 이 서비스를 불러 한다.
 * 답은 지금은 원문만 저장한다. 품목으로 바꾸는 건 5단계(LLM).
 */
@Service
class LedgerQuestionService(
    private val questionRepository: LedgerQuestionRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val orderProperties: LedgerOrderProperties,
) {
    private val log = KotlinLogging.logger {}

    /** 결제가 생기면 같은 트랜잭션에서 부른다. 묻지 않기로 한 가맹점 · 음수(취소) 결제는 묻지 않는다 */
    fun createFor(transaction: LedgerTransaction, merchant: LedgerMerchant, now: ZonedDateTime) {
        if (merchant.askPolicy == LedgerAskPolicy.NEVER || transaction.amount.signum() <= 0) return
        if (questionRepository.findByTransactionId(transaction.id) != null) return
        // 그 사이 주문내역에서 품목을 찾으면 묻지 않는다 (LedgerOrderService)
        questionRepository.save(LedgerQuestion(transaction.chatId, transaction.id, now.plus(orderProperties.questionDelay)))
    }

    /** 결제가 취소되면 아직 답하지 않은 질문을 닫는다 */
    fun cancelFor(transactionId: Long) {
        questionRepository.findByTransactionId(transactionId)?.takeIf { it.open }?.cancel()
    }

    /** 보낼 차례가 된 질문 (bot 이 보낸다) */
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

    /** 다시 보내도 소용없는 실패 (봇 차단 등) */
    @Transactional
    fun giveUp(questionId: Long) {
        questionRepository.findById(questionId).orElseThrow().skip()
    }

    /**
     * 글로 받은 답. 질문 메시지에 답장했으면 그 질문, 아니면 가장 최근에 물어본 미응답 질문에 단다.
     * 답할 질문이 없으면 null.
     */
    @Transactional
    fun answer(chatId: Long, replyToMessageId: Int?, text: String, now: ZonedDateTime): QuestionView? {
        val question = findTarget(chatId, replyToMessageId) ?: return null
        question.answer(text.trim(), now)
        return view(question)
    }

    /** 답을 달 질문 (answer 와 같은 기준). 사진 답은 먼저 질문을 찾아 사진을 읽은 뒤 answerQuestion 으로 단다 */
    @Transactional(readOnly = true)
    fun target(chatId: Long, replyToMessageId: Int?): QuestionView? = findTarget(chatId, replyToMessageId)?.let { view(it) }

    @Transactional
    fun answerQuestion(chatId: Long, questionId: Long, text: String, now: ZonedDateTime): QuestionView {
        val question = openQuestion(chatId, questionId)
        question.answer(text.trim(), now)
        return view(question)
    }

    /** 결제의 질문 (상태와 상관없이). 품목을 고친 뒤 질문 메시지를 바꿀 때 */
    @Transactional(readOnly = true)
    fun byTransaction(chatId: Long, transactionId: Long): QuestionView? = questionRepository.findByTransactionId(transactionId)?.takeIf { it.chatId == chatId }?.let { view(it) }

    /** 이 메시지로 보낸 질문 (상태와 상관없이). 결제 메시지에 "삭제" 로 답장했을 때 결제를 찾는다 */
    @Transactional(readOnly = true)
    fun byMessage(chatId: Long, messageId: Int): QuestionView? = questionRepository.findByChatIdAndTelegramMessageId(chatId, messageId)?.let { view(it) }

    /** 답장한 메시지가 이미 답한 질문(품목이 있는 결제)이면 그 질문. 품목 고치기에 쓴다 */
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
        if (!question.open) botError("이미 ${question.status.label} 질문이다옹")
        return question
    }

    /** 결제에 대해 다시 묻는다 (질문이 없던 결제면 새로 만든다). 봇이 곧 질문을 보낸다 */
    @Transactional
    fun reask(chatId: Long, transactionId: Long, now: ZonedDateTime): QuestionView {
        val transaction = transactionRepository.findById(transactionId).orElse(null)?.takeIf { it.chatId == chatId } ?: botError("없는 결제다옹: #$transactionId")
        if (transaction.canceledAt != null) botError("취소된 결제는 다시 묻지 않는다옹: #$transactionId")
        val question = questionRepository.findByTransactionId(transactionId)
        if (question != null && question.open) botError("이미 ${question.status.label} 질문이다옹")
        val reopened = question?.apply { reopen(now) } ?: questionRepository.save(LedgerQuestion(chatId, transactionId, now))
        withLogFields(LogFields.TRANSACTION_ID to transactionId, LogFields.QUESTION_ID to reopened.id) { log.info { "다시 묻기로 함" } }
        return view(reopened)
    }

    /** 버튼: 같은 가맹점에 했던 답(index 는 1부터, 질문에 보여준 순서)을 그대로 쓴다 */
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

    /** 이 가맹점은 앞으로 묻지 않는다 (지금 질문도 건너뜀) */
    @Transactional
    fun neverAsk(chatId: Long, questionId: Long): QuestionView {
        val question = openQuestion(chatId, questionId)
        transactionRepository.findById(question.transactionId).orElseThrow().merchantId
            ?.let { merchantRepository.findById(it).orElseThrow().neverAsk() }
        question.skip()
        return view(question)
    }

    /** 최근 질문 100개 (답 포함). status 를 주면 그 상태만 */
    @Transactional(readOnly = true)
    fun questions(chatId: Long, status: LedgerQuestionStatus? = null): List<QuestionView> {
        val questions = if (status == null) {
            questionRepository.findTop100ByChatIdOrderByIdDesc(chatId)
        } else {
            questionRepository.findTop100ByChatIdAndStatusOrderByIdDesc(chatId, status)
        }
        return questions.map { view(it) }
    }

    /** 아직 답하지 않은 질문 (최근 것부터 20개) */
    @Transactional(readOnly = true)
    fun openQuestions(chatId: Long): List<QuestionView> = questionRepository.findTop20ByChatIdAndStatusInOrderByAskAtDesc(chatId, OPEN).map { view(it) }

    private fun openQuestion(chatId: Long, questionId: Long): LedgerQuestion {
        val question = questionRepository.findById(questionId).orElse(null)?.takeIf { it.chatId == chatId } ?: botError("${questionId}번 질문이 없다옹")
        if (!question.open) botError("이미 ${question.status.label} 질문이다옹")
        return question
    }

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
            merchant = merchant?.displayName ?: "(가맹점 모름)",
            amount = transaction.amount,
            currency = transaction.currency,
            paidAt = transaction.paidAt,
            paymentMethod = transaction.paymentMethod,
            choices = merchant?.let { recentAnswers(it.id) } ?: emptyList(),
            answer = question.answerText,
        )
    }

    companion object {
        private val OPEN = listOf(LedgerQuestionStatus.WAITING, LedgerQuestionStatus.ASKED)

        /** 버튼으로 보여줄 최근 답 수 */
        const val MAX_CHOICES = 3
    }
}

data class QuestionView(
    val id: Long,
    val transactionId: Long,
    val chatId: Long,
    /** 보낸 질문 메시지 id (보내기 전이면 null) */
    val telegramMessageId: Int?,
    val status: LedgerQuestionStatus,
    val merchant: String,
    val amount: BigDecimal,
    val currency: String,
    val paidAt: ZonedDateTime,
    val paymentMethod: String?,
    /** 같은 가맹점에 했던 최근 답 (버튼 선택지) */
    val choices: List<String>,
    val answer: String?,
)

val LedgerQuestionStatus.label: String
    get() = when (this) {
        LedgerQuestionStatus.WAITING, LedgerQuestionStatus.ASKED -> "답을 기다리는"
        LedgerQuestionStatus.ANSWERED -> "답한"
        LedgerQuestionStatus.SKIPPED -> "건너뛴"
        LedgerQuestionStatus.CANCELED -> "결제가 취소된"
    }
