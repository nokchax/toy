package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.ledger.ChatDirection
import com.nokchax.toy.common.domain.ledger.LedgerChatMessageRepository
import com.nokchax.toy.common.domain.notification.NotificationMessage
import com.nokchax.toy.common.domain.notification.NotificationRepository
import com.nokchax.toy.common.ledger.chat.LedgerChatService
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.ZonedDateTime

@SpringBootTest
@ActiveProfiles("test")
class LedgerChatRecordTest(
    @Autowired private val chatService: LedgerChatService,
    @Autowired private val chatRepository: LedgerChatMessageRepository,
    @Autowired private val notificationRepository: NotificationRepository,
    @Autowired private val transaction: TransactionTemplate,
    @Autowired private val jdbc: JdbcTemplate,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    private val chatId = 100L

    @BeforeEach
    @AfterEach
    fun clean() {
        runCatching { jdbc.execute("alter table $BROKEN rename to $TABLE") }
        chatRepository.deleteAll()
        notificationRepository.deleteAll()
    }

    private fun breakChatTable() = jdbc.execute("alter table $TABLE rename to $BROKEN")

    @Test
    fun `대화 기록이 실패해도 부른 쪽에 예외를 던지지 않는다`() {
        breakChatTable()
        assertThatCode { chatService.record(chatId, ChatDirection.OUT, "안녕") }.doesNotThrowAnyException()
    }

    @Test
    fun `대화 기록이 실패해도 바깥 트랜잭션의 작업은 커밋된다`() {
        breakChatTable()
        assertThatCode {
            transaction.executeWithoutResult {
                notificationRepository.save(NotificationMessage(chatId, "바깥 작업", null, ZonedDateTime.now()))
                chatService.record(chatId, ChatDirection.OUT, "안녕")
            }
        }.doesNotThrowAnyException()
        assertThat(notificationRepository.count()).isEqualTo(1)
    }

    @Test
    fun `커밋이 끝난 뒤(afterCommit)에 불려도 대화가 저장된다`() {
        transaction.executeWithoutResult {
            notificationRepository.save(NotificationMessage(chatId, "크롤 알림", null, ZonedDateTime.now()))
            TransactionSynchronizationManager.registerSynchronization(
                object : TransactionSynchronization {
                    override fun afterCommit() = chatService.record(chatId, ChatDirection.OUT, "커밋 뒤에 보냄")
                },
            )
        }
        assertThat(chatRepository.findAll().map { it.text }).containsExactly("커밋 뒤에 보냄")
    }

    companion object {
        private const val TABLE = "ledger_chat_messages"
        private const val BROKEN = "ledger_chat_messages_broken"
    }
}
