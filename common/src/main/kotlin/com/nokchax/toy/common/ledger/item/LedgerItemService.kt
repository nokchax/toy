package com.nokchax.toy.common.ledger.item

import com.nokchax.toy.common.domain.ledger.LedgerItemSource
import com.nokchax.toy.common.domain.ledger.LedgerQuestion
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.getInChat
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.ZonedDateTime

/** 결제의 품목: 답을 해석한 결과 저장, 보기, 고치기 */
@Service
class LedgerItemService(
    private val questionRepository: LedgerQuestionRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val writer: LedgerItemWriter,
    private val reader: PaymentItemsReader,
) {
    private val log = KotlinLogging.logger {}

    @Transactional(readOnly = true)
    fun pendingInterpretations(): List<InterpretTask> = questionRepository
        .findTop10ByStatusAndInterpretedAtIsNullAndInterpretAttemptsLessThanOrderByAnsweredAt(LedgerQuestionStatus.ANSWERED, LedgerQuestion.MAX_INTERPRET_ATTEMPTS)
        .map { interpretTask(it) }

    @Transactional
    fun saveInterpretation(questionId: Long, items: List<NewItem>, now: ZonedDateTime): List<ItemView> {
        val question = questionRepository.findById(questionId).orElseThrow()
        val transaction = transactionRepository.findById(question.transactionId).orElseThrow()
        val saved = writer.replace(transaction, items, LedgerItemSource.ANSWER)
        question.markInterpreted(now)
        return saved
    }

    @Transactional
    fun interpretFailed(questionId: Long, error: String, giveUp: Boolean) {
        questionRepository.findById(questionId).orElseThrow().interpretFailed(error, giveUp)
    }

    @Transactional(readOnly = true)
    fun paymentItems(chatId: Long, transactionId: Long): PaymentItems = reader.read(transactionRepository.getInChat(chatId, transactionId))

    @Transactional
    fun revise(chatId: Long, transactionId: Long, items: List<NewItem>): PaymentItems {
        val transaction = transactionRepository.getInChat(chatId, transactionId)
        val saved = writer.replace(transaction, items, LedgerItemSource.ANSWER)
        withLogFields(LogFields.TRANSACTION_ID to transaction.id) { log.info { "품목을 ${saved.size}개로 고침" } }
        return reader.read(transaction)
    }

    private fun interpretTask(question: LedgerQuestion): InterpretTask {
        val transaction = transactionRepository.findById(question.transactionId).orElseThrow()
        return InterpretTask(question.id, transaction.id, question.chatId, question.telegramMessageId, reader.paymentInfo(transaction), question.answerText ?: "")
    }
}
