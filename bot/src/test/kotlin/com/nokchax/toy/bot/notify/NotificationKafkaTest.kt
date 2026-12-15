package com.nokchax.toy.bot.notify

import com.nokchax.toy.bot.telegram.SendException
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.notification.Notification
import com.nokchax.toy.common.domain.notification.NotificationRepository
import com.nokchax.toy.common.domain.notification.NotificationStatus
import com.nokchax.toy.common.domain.notification.Notifier
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.doThrow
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
@EmbeddedKafka(topics = [Notification.TOPIC])
class NotificationKafkaTest(
    @Autowired private val notifier: Notifier,
    @Autowired private val dispatcher: NotificationDispatcher,
    @Autowired private val repository: NotificationRepository,
    @Autowired private val kafka: KafkaTemplate<String, String>,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    @BeforeEach
    fun setUp() {
        repository.deleteAll()
        `when`(sender.enabled).thenReturn(true)
    }

    private fun stored() = await().atMost(Duration.ofSeconds(10)).until({ repository.findAll() }, { it.isNotEmpty() }).single()

    @Test
    fun `토픽으로 받은 알림은 바로 한 번 보내고 SENT 로 저장한다`() {
        notifier.send(100, "web 로그인", 7)

        val message = stored()
        assertThat(message.status).isEqualTo(NotificationStatus.SENT)
        assertThat(message.sentAt).isNotNull()
        assertThat(listOf(message.chatId, message.crawlId)).containsExactly(100L, 7L)
        assertThat(message.body).isEqualTo("web 로그인")
        dispatcher.sweep()
        verify(sender, times(1)).send(anyLong(), anyString(), anyList(), anyBoolean())
    }

    @Test
    fun `일시 실패는 다음 시도 시각을 정해 PENDING 으로 저장한다`() {
        doThrow(SendException("429", permanent = false)).`when`(sender).send(anyLong(), anyString(), anyList(), anyBoolean())

        notifier.send(100, "새 항목")

        val message = stored()
        assertThat(message.status).isEqualTo(NotificationStatus.PENDING)
        assertThat(message.retryCount).isEqualTo(1)
        assertThat(message.nextAttemptAt).isAfter(ZonedDateTime.now())
    }

    @Test
    fun `영구 실패는 FAILED 로 저장한다`() {
        doThrow(SendException("chat not found", permanent = true)).`when`(sender).send(anyLong(), anyString(), anyList(), anyBoolean())

        notifier.send(100, "새 항목")

        assertThat(stored().status).isEqualTo(NotificationStatus.FAILED)
    }

    @Test
    fun `예전 버전이 보낸 앱 이름 신호는 넘기고 다음 알림을 보낸다`() {
        kafka.send(Notification.TOPIC, "toy-web")
        notifier.send(100, "새 항목")

        assertThat(stored().status).isEqualTo(NotificationStatus.SENT)
        verify(sender, times(1)).send(anyLong(), anyString(), anyList(), anyBoolean())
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
