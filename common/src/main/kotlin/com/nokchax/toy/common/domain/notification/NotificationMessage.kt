package com.nokchax.toy.common.domain.notification

import com.nokchax.toy.common.domain.BaseEntity
import com.nokchax.toy.common.function.ellipsis
import jakarta.persistence.*
import java.time.Duration
import java.time.ZonedDateTime

@Entity
@Table(name = "notification_messages")
class NotificationMessage(
    @Column(nullable = false)
    val chatId: Long,

    body: String,

    val crawlId: Long? = null,

    nextAttemptAt: ZonedDateTime,
) : BaseEntity() {

    @Column(nullable = false, length = MAX_LENGTH)
    val body: String = body.ellipsis(MAX_LENGTH)

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    var status: NotificationStatus = NotificationStatus.PENDING
        protected set

    @Column(nullable = false)
    var retryCount: Int = 0
        protected set

    @Column(nullable = false)
    var nextAttemptAt: ZonedDateTime = nextAttemptAt
        protected set

    var sentAt: ZonedDateTime? = null
        protected set

    @Column(length = 1000)
    var lastError: String? = null
        protected set

    fun markSent(now: ZonedDateTime) {
        status = NotificationStatus.SENT
        sentAt = now
    }

    fun markFailed(error: String) {
        status = NotificationStatus.FAILED
        lastError = error.ellipsis(1000)
    }

    fun markRetry(now: ZonedDateTime, error: String, retryAfter: Duration? = null) {
        retryCount += 1
        lastError = error.ellipsis(1000)
        if (retryCount >= MAX_RETRIES) {
            status = NotificationStatus.FAILED
            return
        }
        nextAttemptAt = now.plus(retryAfter ?: Duration.ofMinutes(1L shl (retryCount - 1)))
    }

    companion object {
        const val MAX_LENGTH = 4096
        const val MAX_RETRIES = 6
    }
}

enum class NotificationStatus {
    PENDING,
    SENT,
    FAILED,
}
