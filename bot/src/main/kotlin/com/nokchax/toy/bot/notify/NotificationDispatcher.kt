package com.nokchax.toy.bot.notify

import com.nokchax.toy.bot.telegram.SendException
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.notification.Notification
import com.nokchax.toy.common.domain.notification.NotificationMessage
import com.nokchax.toy.common.domain.notification.NotificationRepository
import com.nokchax.toy.common.domain.notification.NotificationStatus
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.inJob
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class NotificationDispatcher(
    private val repository: NotificationRepository,
    private val sender: TelegramSender,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}

    /**
     * 보내고 결과를 DB 에 저장한 뒤에 리스너가 끝나야 offset 이 커밋된다 (ack-mode: record).
     * 저장이 실패해도 예외를 던지지 않는다. 던지면 컨테이너가 같은 레코드를 다시 줘서 이미 보낸 알림이 또 나간다.
     */
    @KafkaListener(topics = [Notification.TOPIC], groupId = "toy-bot", autoStartup = Notification.KAFKA_ENABLED)
    fun onPublished(record: ConsumerRecord<String, String>) = inJob("notification") {
        val notification = Notification.from(record) ?: return@inJob log.info { "알림이 아닌 레코드는 넘긴다: ${record.value()}" }
        val message = notification.toMessage(clock.now())
        try {
            if (sender.enabled) deliver(message) else repository.save(message)
        } catch (e: Exception) {
            log.error(e) { "kafka 로 받은 알림의 결과를 저장하지 못함" }
        }
    }

    @Scheduled(fixedDelayString = "\${toy.notification.sweep-interval:30s}")
    fun sweep() = inJob("notification") { dispatchPending() }

    fun dispatchPending(): Int {
        if (!sender.enabled) return 0

        return repository.findTop50ByStatusAndNextAttemptAtLessThanEqualOrderById(NotificationStatus.PENDING, clock.now())
            .count { withLogFields(LogFields.NOTIFICATION_ID to it.id) { deliver(it) } }
    }

    private fun deliver(message: NotificationMessage): Boolean {
        val sent = send(message)
        repository.save(message)
        return sent
    }

    private fun send(message: NotificationMessage): Boolean = try {
        sender.send(message.chatId, message.body, preview = true)
        message.markSent(clock.now())
        log.info { "알림 보냄" }
        true
    } catch (e: SendException) {
        log.warn { "알림 발송 실패 (다시 안 보냄=${e.permanent}): ${e.message}" }
        recordFailure(message, e)
        false
    }

    private fun recordFailure(message: NotificationMessage, e: SendException) {
        val reason = e.message ?: ""
        if (e.permanent) message.markFailed(reason) else message.markRetry(clock.now(), reason, e.retryAfter)
    }
}
