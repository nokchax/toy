package com.nokchax.toy.common.domain.notification

import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationEventPublisher
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.event.TransactionalEventListener
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.ZonedDateTime

/**
 * 알림을 kafka 로 bot 에 넘긴다. 발행이 실패하거나 kafka 를 안 쓰면 DB 에 PENDING 으로 쌓아 bot 의 sweep 이 보낸다.
 * 발행 결과를 기다리는 시간은 toy-common.yaml 의 producer 타임아웃(max.block.ms, delivery.timeout.ms)이 정한다.
 */
@Component
class Notifier(
    private val kafka: KafkaTemplate<String, String>,
    @Value(Notification.KAFKA_ENABLED) private val kafkaEnabled: Boolean,
    private val repository: NotificationRepository,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val log = KotlinLogging.logger {}

    /** AFTER_COMMIT 에서는 끝난 트랜잭션이 아직 스레드에 묶여 있어서 새 트랜잭션을 열어야 저장이 커밋된다. */
    private val newTransaction = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    /** 지금 트랜잭션이 커밋된 뒤에 보낸다. 롤백되면 보내지 않고, 트랜잭션 밖이면 바로 보낸다. */
    fun send(chatId: Long, body: String, crawlId: Long? = null) = eventPublisher.publishEvent(Notification(chatId, body, crawlId))

    @TransactionalEventListener(fallbackExecution = true)
    fun publish(notification: Notification) {
        if (kafkaEnabled && published(notification)) return
        newTransaction.executeWithoutResult { repository.save(notification.toMessage(ZonedDateTime.now(clock))) }
    }

    private fun published(notification: Notification): Boolean = try {
        kafka.send(notification.toRecord()).get()
        true
    } catch (e: Exception) {
        log.warn { "알림 발행 실패, DB 에 쌓아 sweep 이 보낸다: ${e.message}" }
        false
    }
}
