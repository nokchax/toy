package com.nokchax.toy.common.domain.notification

import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionalEventListener

/**
 * 커밋된 알림이 있다고 bot 에 바로 알린다. 무엇을 보낼지는 bot 이 DB 의 PENDING 을 읽어 정하므로 값은 보낸 앱 이름뿐이다.
 * 발행이 실패해도 알림은 DB 에 남아 bot 의 sweep 이 보낸다.
 */
@Component
@ConditionalOnExpression(NotificationsEnqueued.KAFKA_ENABLED)
class NotificationPublisher(
    private val kafka: KafkaTemplate<String, String>,
    @Value("\${spring.application.name}") private val app: String,
) {
    private val log = KotlinLogging.logger {}

    @TransactionalEventListener(fallbackExecution = true)
    fun onEnqueued(event: NotificationsEnqueued) {
        try {
            kafka.send(NotificationsEnqueued.TOPIC, app).whenComplete { _, e -> if (e != null) warn(e) }
        } catch (e: Exception) {
            warn(e)
        }
    }

    private fun warn(e: Throwable) = log.warn { "알림 발행 실패, sweep 이 보낸다: ${e.message}" }
}
