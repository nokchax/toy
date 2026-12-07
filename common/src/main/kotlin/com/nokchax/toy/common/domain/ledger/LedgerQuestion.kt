package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import com.nokchax.toy.common.function.ellipsis
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import java.time.ZonedDateTime

// 발송 큐 역할도 한다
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

    // ANSWERED 인데 null 이면 bot 이 해석할 차례
    var interpretedAt: ZonedDateTime? = null
        protected set

    @Column(nullable = false)
    var interpretAttempts: Int = 0
        protected set

    @Column(length = 1000)
    var interpretError: String? = null
        protected set

    fun markInterpreted(at: ZonedDateTime) {
        interpretedAt = at
        interpretError = null
    }

    fun interpretFailed(error: String, giveUp: Boolean) {
        interpretAttempts = if (giveUp) MAX_INTERPRET_ATTEMPTS else interpretAttempts + 1
        interpretError = error.ellipsis(1000)
    }

    val open: Boolean get() = status == LedgerQuestionStatus.WAITING || status == LedgerQuestionStatus.ASKED

    fun attachMessage(messageId: Int) {
        telegramMessageId = messageId
    }

    fun markAsked(messageId: Int, at: ZonedDateTime) {
        status = LedgerQuestionStatus.ASKED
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

    // 전에 받은 답은 새 답이 올 때까지 남는다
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
        const val MAX_INTERPRET_ATTEMPTS = 3
    }
}

enum class LedgerQuestionStatus {
    WAITING,
    ASKED,
    ANSWERED,
    SKIPPED,
    CANCELED,
}

enum class LedgerAskPolicy {
    ASK,
    NEVER,
}
