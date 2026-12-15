package com.nokchax.toy.common.domain.notification

import org.apache.kafka.common.serialization.StringDeserializer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationEventPublisher
import org.springframework.kafka.core.DefaultKafkaConsumerFactory
import org.springframework.kafka.test.EmbeddedKafkaBroker
import org.springframework.kafka.test.context.EmbeddedKafka
import org.springframework.kafka.test.utils.KafkaTestUtils
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.ZonedDateTime

@SpringBootTest(properties = ["spring.application.name=toy-test"])
@EmbeddedKafka(topics = [NotificationsEnqueued.TOPIC])
class NotificationPublisherTest(
    @Autowired private val repository: NotificationRepository,
    @Autowired private val eventPublisher: ApplicationEventPublisher,
    @Autowired private val transaction: TransactionTemplate,
    @Autowired private val broker: EmbeddedKafkaBroker,
) {
    @Test
    fun `커밋된 알림만 토픽에 알린다`() {
        enqueue(commit = false)
        enqueue(commit = true)

        val consumer = DefaultKafkaConsumerFactory(KafkaTestUtils.consumerProps(broker, "test", true), StringDeserializer(), StringDeserializer()).createConsumer()
        broker.consumeFromAnEmbeddedTopic(consumer, NotificationsEnqueued.TOPIC)
        val records = KafkaTestUtils.getRecords(consumer, Duration.ofSeconds(5))

        assertThat(records.map { it.value() }).containsExactly("toy-test")
        consumer.close()
    }

    private fun enqueue(commit: Boolean) = transaction.executeWithoutResult {
        repository.save(NotificationMessage(100, "새 항목", nextAttemptAt = ZonedDateTime.now()))
        eventPublisher.publishEvent(NotificationsEnqueued)
        if (!commit) it.setRollbackOnly()
    }

    companion object {
        // @EmbeddedKafka 가 남긴 시스템 속성이 뒤에 뜨는 다른 테스트 컨텍스트의 kafka 를 켜지 않게 한다
        @JvmStatic
        @AfterAll
        fun clearBroker() {
            System.clearProperty("spring.kafka.bootstrap-servers")
        }
    }
}
