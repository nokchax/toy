package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import com.nokchax.toy.common.function.ellipsis
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import java.time.ZonedDateTime

@Entity
@Table(name = "ledger_questions")
class LedgerQuestion(
    @Column(nullable = false)
    val chatId: Long,

    @Column(nullable = false, unique = true)
    val transactionId: Long,

    askAt: ZonedDateTime,
) : BaseEntity() {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    var status: LedgerQuestionStatus = LedgerQuestionStatus.WAITING
        protected set

    @Column(nullable = false)
    var askAt: ZonedDateTime = askAt
        protected set

    var askedAt: ZonedDateTime? = null
        protected set

    var telegramMessageId: Int? = null
        protected set

    @Column(length = ANSWER_LENGTH)
    var answerText: String? = null
        protected set

    var answeredAt: ZonedDateTime? = null
        protected set

    var interpretedAt: ZonedDateTime? = null
        protected set

    @Column(nullable = false)
    var interpretAttempts: Int = 0
        protected set

    @Column(length = INTERPRET_ERROR_LENGTH)
    var interpretError: String? = null
        protected set

    fun markInterpreted(at: ZonedDateTime) {
        interpretedAt = at
        interpretError = null
    }

    fun interpretFailed(error: String, giveUp: Boolean) {
        interpretAttempts = if (giveUp) MAX_INTERPRET_ATTEMPTS else interpretAttempts + 1
        interpretError = error.ellipsis(INTERPRET_ERROR_LENGTH)
    }

    val open: Boolean get() = status.open

    val firstAskPending: Boolean get() = status == LedgerQuestionStatus.WAITING && telegramMessageId == null && answerText == null

    fun attachMessage(messageId: Int) {
        telegramMessageId = messageId
    }

    /** 보내는 사이 닫힌 질문은 다시 열지 않는다. 답장을 알아보도록 메시지 번호는 남긴다 */
    fun markAsked(messageId: Int, at: ZonedDateTime) {
        if (open) status = LedgerQuestionStatus.ASKED
        telegramMessageId = messageId
        askedAt = at
    }

    fun retryAt(at: ZonedDateTime) {
        askAt = at
    }

    fun answer(text: String, at: ZonedDateTime) {
        status = LedgerQuestionStatus.ANSWERED
        answerText = text.ellipsis(ANSWER_LENGTH)
        answeredAt = at
        interpretedAt = null
        interpretAttempts = 0
        interpretError = null
    }

    fun reopen(at: ZonedDateTime) {
        status = LedgerQuestionStatus.WAITING
        askAt = at
        askedAt = null
    }

    fun skip() {
        status = LedgerQuestionStatus.SKIPPED
    }

    fun cancel() {
        status = LedgerQuestionStatus.CANCELED
    }

    companion object {
        const val ANSWER_LENGTH = 1000
        const val INTERPRET_ERROR_LENGTH = 1000
        const val MAX_INTERPRET_ATTEMPTS = 3
    }
}

enum class LedgerQuestionStatus(
    val open: Boolean,
    val label: String,
) {
    WAITING(true, "답을 기다리는"),
    ASKED(true, "답을 기다리는"),
    ANSWERED(false, "답한"),
    SKIPPED(false, "건너뛴"),
    CANCELED(false, "결제가 취소된"),
}

interface LedgerQuestionRepository : JpaRepository<LedgerQuestion, Long> {
    fun findTop20ByStatusAndAskAtLessThanEqualOrderByAskAt(status: LedgerQuestionStatus, now: ZonedDateTime): List<LedgerQuestion>

    fun findByTransactionId(transactionId: Long): LedgerQuestion?

    fun findAllByTransactionIdIn(transactionIds: Collection<Long>): List<LedgerQuestion>

    fun findTop100ByChatIdOrderByIdDesc(chatId: Long): List<LedgerQuestion>

    fun findTop100ByChatIdAndStatusOrderByIdDesc(chatId: Long, status: LedgerQuestionStatus): List<LedgerQuestion>

    fun findByChatIdAndTelegramMessageId(chatId: Long, telegramMessageId: Int): LedgerQuestion?

    fun findFirstByChatIdAndStatusOrderByAskedAtDesc(chatId: Long, status: LedgerQuestionStatus): LedgerQuestion?

    fun findTop10ByStatusAndInterpretedAtIsNullAndInterpretAttemptsLessThanOrderByAnsweredAt(
        status: LedgerQuestionStatus,
        attempts: Int,
    ): List<LedgerQuestion>

    fun findTop20ByChatIdAndStatusInOrderByAskAtDesc(chatId: Long, statuses: Collection<LedgerQuestionStatus>): List<LedgerQuestion>

    @Query(
        """
        SELECT q.answerText FROM LedgerQuestion q, LedgerTransaction t
         WHERE t.id = q.transactionId AND t.merchantId = :merchantId
           AND q.status = com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus.ANSWERED
         ORDER BY q.answeredAt DESC
         LIMIT 20
        """,
    )
    fun findRecentAnswers(merchantId: Long): List<String>
}
