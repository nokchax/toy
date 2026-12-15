package com.nokchax.toy.bot.notify

import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.notification.NotificationMessage
import com.nokchax.toy.common.domain.notification.NotificationRepository
import com.nokchax.toy.common.domain.notification.NotificationStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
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
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.time.ZonedDateTime

@SpringBootTest
@ActiveProfiles("test")
class NotificationDispatcherTest(
    @Autowired private val dispatcher: NotificationDispatcher,
    @Autowired private val repository: NotificationRepository,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    @BeforeEach
    fun setUp() {
        repository.deleteAll()
        `when`(sender.enabled).thenReturn(true)
    }

    @Test
    fun `sweep 은 PENDING 알림을 보내 SENT 로 저장하고 다시 보내지 않는다`() {
        val id = repository.save(NotificationMessage(100, "새 항목", 1, ZonedDateTime.now())).id

        dispatcher.sweep()
        dispatcher.sweep()

        assertThat(repository.findById(id).get().status).isEqualTo(NotificationStatus.SENT)
        verify(sender, times(1)).send(anyLong(), anyString(), anyList(), anyBoolean())
    }
}
