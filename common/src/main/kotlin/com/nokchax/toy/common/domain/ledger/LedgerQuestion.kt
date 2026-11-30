package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import com.nokchax.toy.common.function.ellipsis
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import java.time.ZonedDateTime

/** 결제 하나에 대해 봇이 "무엇을 샀는지" 묻는 질문. 발송 큐 역할도 한다 */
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

    /** 답을 품목으로 바꾼 시각. ANSWERED 인데 null 이면 bot 이 해석할 차례 */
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

    /** 해석 실패. giveUp 이면 다시 시도하지 않는다 */
    fun interpretFailed(error: String, giveUp: Boolean) {
        interpretAttempts = if (giveUp) MAX_INTERPRET_ATTEMPTS else interpretAttempts + 1
        interpretError = error.ellipsis(1000)
    }

    /** 아직 답할 수 있는 질문 (보내기 전이거나 보낸 뒤 답이 없음) */
    val open: Boolean get() = status == LedgerQuestionStatus.WAITING || status == LedgerQuestionStatus.ASKED

    /** 묻지 않고 채운 결제(주문내역)를 알린 메시지. 그 메시지에 답장하면 품목을 고친다 */
    fun attachMessage(messageId: Int) {
        telegramMessageId = messageId
    }

    fun markAsked(messageId: Int, at: ZonedDateTime) {
        status = LedgerQuestionStatus.ASKED
        telegramMessageId = messageId
        askedAt = at
    }

    /** 보내기가 잠깐 실패하면 나중에 다시 보낸다 */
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

    /** 다시 묻는다: 보낼 차례로 되돌린다. 전에 받은 답은 새 답이 올 때까지 남는다 */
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

        /** 해석을 이만큼 실패하면 더 시도하지 않는다 (답 원문은 남는다) */
        const val MAX_INTERPRET_ATTEMPTS = 3
    }
}

enum class LedgerQuestionStatus {
    /** 보낼 차례를 기다림 */
    WAITING,
    ASKED,
    ANSWERED,

    /** 건너뜀 (버튼, 또는 보낼 수 없음) */
    SKIPPED,

    /** 결제가 취소됨 */
    CANCELED,
}

enum class LedgerAskPolicy {
    ASK,

    /** 묻지 않는다 (교통 · 구독 등) */
    NEVER,
}
