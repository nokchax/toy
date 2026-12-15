package com.nokchax.toy.bot.notify

import com.nokchax.toy.bot.telegram.SendException
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.notification.NotificationMessage
import com.nokchax.toy.common.domain.notification.NotificationRepository
import com.nokchax.toy.common.domain.notification.NotificationStatus
import com.nokchax.toy.common.domain.notification.NotificationsEnqueued
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.inJob
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.event.TransactionalEventListener
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.ZonedDateTime
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Component
class NotificationDispatcher(
    private val repository: NotificationRepository,
    private val sender: TelegramSender,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val log = KotlinLogging.logger {}
    private val lock = ReentrantLock()

    /**
     * AFTER_COMMIT 리스너 안에서는 끝난 크롤 트랜잭션이 아직 스레드에 묶여 있어서,
     * 그냥 save 하면 그 트랜잭션에 참여한 채 커밋되지 않고 PENDING 으로 남는다 (→ sweep 이 한 번 더 보냄).
     */
    private val newTransaction = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    @TransactionalEventListener
    fun onEnqueued(event: NotificationsEnqueued) = dispatchPending()

    @KafkaListener(topics = [NotificationsEnqueued.TOPIC], groupId = "toy-bot", autoStartup = NotificationsEnqueued.KAFKA_ENABLED)
    fun onPublished(from: String) = inJob("notification") { dispatchPending() }

    @Scheduled(fixedDelayString = "\${toy.notification.sweep-interval:30s}")
    fun sweep() = inJob("notification") { dispatchPending() }

    fun dispatchPending(): Int {
        if (!sender.enabled) return 0

        return lock.withLock {
            repository.findTop50ByStatusAndNextAttemptAtLessThanEqualOrderById(NotificationStatus.PENDING, ZonedDateTime.now(clock))
                .count { withLogFields(LogFields.NOTIFICATION_ID to it.id) { deliver(it) } }
        }
    }

    private fun deliver(message: NotificationMessage): Boolean {
        val sent = try {
            sender.send(message.chatId, message.body, preview = true)
            message.markSent(ZonedDateTime.now(clock))
            log.info { "알림 보냄" }
            true
        } catch (e: SendException) {
            log.warn { "알림 발송 실패 (다시 안 보냄=${e.permanent}): ${e.message}" }
            if (e.permanent) message.markFailed(e.message ?: "") else message.markRetry(ZonedDateTime.now(clock), e.message ?: "", e.retryAfter)
            false
        }

        newTransaction.executeWithoutResult { repository.save(message) }
        return sent
    }
}
