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

    /** 아직 답할 수 있는 질문 (보내기 전이거나 보낸 뒤 답이 없음) */
    val open: Boolean get() = status == LedgerQuestionStatus.WAITING || status == LedgerQuestionStatus.ASKED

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
    }

    fun skip() {
        status = LedgerQuestionStatus.SKIPPED
    }

    fun cancel() {
        status = LedgerQuestionStatus.CANCELED
    }

    companion object {
        const val ANSWER_LENGTH = 1000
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
