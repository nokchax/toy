package com.nokchax.toy.common.ledger.question

import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestion
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.exception.botError
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.ZonedDateTime

/** 답을 기다리는 질문에 답하기 · 고르기 · 건너뛰기 */
@Service
class LedgerQuestionAnswerService(
    private val questionRepository: LedgerQuestionRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val reader: QuestionReader,
) {
    @Transactional(readOnly = true)
    fun target(chatId: Long, replyToMessageId: Int?): QuestionView? = findTarget(chatId, replyToMessageId)?.let { reader.read(it) }

    @Transactional
    fun answer(chatId: Long, replyToMessageId: Int?, text: String, now: ZonedDateTime): QuestionView? {
        val question = findTarget(chatId, replyToMessageId) ?: return null
        question.answer(text.trim(), now)
        return reader.read(question)
    }

    @Transactional
    fun answerQuestion(chatId: Long, questionId: Long, text: String, now: ZonedDateTime): QuestionView {
        val question = openQuestion(chatId, questionId)
        question.answer(text.trim(), now)
        return reader.read(question)
    }

    @Transactional
    fun pick(chatId: Long, questionId: Long, index: Int, now: ZonedDateTime): QuestionView {
        val question = openQuestion(chatId, questionId)
        val answer = reader.transactionOf(question).merchantId?.let { reader.recentAnswers(it) }?.getOrNull(index - 1) ?: botError("그 선택지는 이제 없다옹. 글로 답해줘라옹")

        question.answer(answer, now)
        return reader.read(question)
    }

    @Transactional
    fun skip(chatId: Long, questionId: Long): QuestionView {
        val question = openQuestion(chatId, questionId)
        question.skip()
        return reader.read(question)
    }

    @Transactional
    fun neverAsk(chatId: Long, questionId: Long): QuestionView {
        val question = openQuestion(chatId, questionId)
        reader.transactionOf(question).merchantId
            ?.let { merchantRepository.findById(it).orElseThrow().neverAsk() }
        question.skip()
        return reader.read(question)
    }

    /** 답장한 질문, 답장이 아니면 가장 최근에 물은 질문 */
    private fun findTarget(chatId: Long, replyToMessageId: Int?): LedgerQuestion? {
        val question = replyToMessageId?.let { questionRepository.findByChatIdAndTelegramMessageId(chatId, it) }
            ?: questionRepository.findFirstByChatIdAndStatusOrderByAskedAtDesc(chatId, LedgerQuestionStatus.ASKED)
            ?: return null
        return question.requireOpen()
    }

    private fun openQuestion(chatId: Long, questionId: Long): LedgerQuestion {
        val question = questionRepository.findById(questionId).orElse(null)?.takeIf { it.chatId == chatId } ?: botError("${questionId}번 질문이 없다옹")
        return question.requireOpen()
    }

    private fun LedgerQuestion.requireOpen(): LedgerQuestion = takeIf { it.open } ?: botError("이미 ${status.label} 질문이다옹")
}
