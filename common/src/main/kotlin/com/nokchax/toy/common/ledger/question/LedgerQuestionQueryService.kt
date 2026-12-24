package com.nokchax.toy.common.ledger.question

import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 질문과 답 조회 */
@Service
@Transactional(readOnly = true)
class LedgerQuestionQueryService(
    private val questionRepository: LedgerQuestionRepository,
    private val reader: QuestionReader,
) {
    fun questions(chatId: Long, status: LedgerQuestionStatus? = null): List<QuestionView> {
        val questions = status?.let { questionRepository.findTop100ByChatIdAndStatusOrderByIdDesc(chatId, it) } ?: questionRepository.findTop100ByChatIdOrderByIdDesc(chatId)
        return questions.map { reader.read(it) }
    }

    fun openQuestions(chatId: Long): List<QuestionView> = questionRepository.findTop20ByChatIdAndStatusInOrderByAskAtDesc(chatId, OPEN).map { reader.read(it) }

    fun byTransaction(chatId: Long, transactionId: Long): QuestionView? = questionRepository.findByTransactionId(transactionId)?.takeIf { it.chatId == chatId }?.let { reader.read(it) }

    fun byMessage(chatId: Long, messageId: Int): QuestionView? = questionRepository.findByChatIdAndTelegramMessageId(chatId, messageId)?.let { reader.read(it) }

    fun answeredByMessage(chatId: Long, messageId: Int): QuestionView? = questionRepository.findByChatIdAndTelegramMessageId(chatId, messageId)
        ?.takeIf { it.status == LedgerQuestionStatus.ANSWERED }
        ?.let { reader.read(it) }

    companion object {
        private val OPEN = LedgerQuestionStatus.entries.filter { it.open }
    }
}
