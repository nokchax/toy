package com.nokchax.toy.common.ledger.question

import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerQuestion
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import java.math.BigDecimal
import java.time.ZonedDateTime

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
) {
    companion object {
        fun of(question: LedgerQuestion, transaction: LedgerTransaction, merchant: LedgerMerchant?, choices: List<String>) = QuestionView(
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
            choices = choices,
            answer = question.answerText,
        )
    }
}
