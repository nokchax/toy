package com.nokchax.toy.bot.notify

import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.notification.NotificationMessage
import com.nokchax.toy.common.domain.notification.NotificationRepository
import com.nokchax.toy.common.domain.notification.NotificationStatus
import com.nokchax.toy.common.domain.notification.NotificationsEnqueued
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.kafka.test.context.EmbeddedKafka
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.time.Duration
import java.time.ZonedDateTime

@SpringBootTest(properties = ["spring.kafka.consumer.auto-offset-reset=earliest"])
@ActiveProfiles("test")
@EmbeddedKafka(topics = [NotificationsEnqueued.TOPIC])
class NotificationKafkaTest(
    @Autowired private val dispatcher: NotificationDispatcher,
    @Autowired private val repository: NotificationRepository,
    @Autowired private val kafka: KafkaTemplate<String, String>,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    @Test
    fun `다른 앱이 쌓은 알림은 sweep 없이 토픽을 받자마자 한 번만 보낸다`() {
        `when`(sender.enabled).thenReturn(true)
        val id = repository.save(NotificationMessage(100, "web 로그인", nextAttemptAt = ZonedDateTime.now())).id

        kafka.send(NotificationsEnqueued.TOPIC, "toy-web")
        kafka.send(NotificationsEnqueued.TOPIC, "toy-web")

        await().atMost(Duration.ofSeconds(10)).until { repository.findById(id).get().status == NotificationStatus.SENT }
        dispatcher.sweep()
        verify(sender, times(1)).send(anyLong(), anyString(), anyList(), anyBoolean())
        assertThat(repository.findById(id).get().sentAt).isNotNull()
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
