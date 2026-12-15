package com.nokchax.toy.common.domain.notification

import org.apache.kafka.common.serialization.StringDeserializer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.kafka.core.DefaultKafkaConsumerFactory
import org.springframework.kafka.test.EmbeddedKafkaBroker
import org.springframework.kafka.test.context.EmbeddedKafka
import org.springframework.kafka.test.utils.KafkaTestUtils
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration

@SpringBootTest(properties = [TOY_COMMON])
@EmbeddedKafka(topics = [Notification.TOPIC])
class NotifierTest(
    @Autowired private val notifier: Notifier,
    @Autowired private val repository: NotificationRepository,
    @Autowired private val transaction: TransactionTemplate,
    @Autowired private val broker: EmbeddedKafkaBroker,
) {
    @Test
    fun `커밋된 알림만 내용을 실어 토픽에 발행하고 DB 에는 쌓지 않는다`() {
        repository.deleteAll()
        transaction.executeWithoutResult {
            notifier.send(100, "롤백된 크롤", 7)
            it.setRollbackOnly()
        }
        transaction.executeWithoutResult { notifier.send(100, "새 항목\n둘째 줄", 7) }
        notifier.send(200, "web 로그인")

        val consumer = DefaultKafkaConsumerFactory(KafkaTestUtils.consumerProps(broker, "test", true), StringDeserializer(), StringDeserializer()).createConsumer()
        broker.consumeFromAnEmbeddedTopic(consumer, Notification.TOPIC)
        val received = KafkaTestUtils.getRecords(consumer, Duration.ofSeconds(5)).map { Notification.from(it) }
        consumer.close()

        assertThat(received).containsExactlyInAnyOrder(Notification(100, "새 항목\n둘째 줄", 7), Notification(200, "web 로그인"))
        assertThat(repository.count()).isZero()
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

@SpringBootTest(properties = [TOY_COMMON, "spring.kafka.bootstrap-servers=localhost:1"])
class NotifierKafkaDownTest(
    @Autowired private val notifier: Notifier,
    @Autowired private val repository: NotificationRepository,
    @Autowired private val transaction: TransactionTemplate,
) {
    @BeforeEach
    fun clean() = repository.deleteAll()

    @Test
    fun `발행이 실패하면 몇 초 안에 DB 에 PENDING 으로 쌓는다`() {
        val startedAt = System.nanoTime()
        transaction.executeWithoutResult { notifier.send(100, "새 항목", 7) }
        val took = Duration.ofNanos(System.nanoTime() - startedAt)

        val message = repository.findAll().single()
        assertThat(listOf(message.chatId, message.crawlId)).containsExactly(100L, 7L)
        assertThat(message.body).isEqualTo("새 항목")
        assertThat(message.status).isEqualTo(NotificationStatus.PENDING)
        assertThat(took).isLessThan(Duration.ofSeconds(5))
    }

    @Test
    fun `롤백된 알림은 DB 에도 쌓지 않는다`() {
        transaction.executeWithoutResult {
            notifier.send(100, "롤백된 크롤", 7)
            it.setRollbackOnly()
        }

        assertThat(repository.count()).isZero()
    }
}

// 운영과 같은 producer 타임아웃으로 확인한다
private const val TOY_COMMON = "spring.config.import=classpath:toy-common.yaml"
