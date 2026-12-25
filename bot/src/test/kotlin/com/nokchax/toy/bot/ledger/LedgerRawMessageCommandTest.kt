package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.reply
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.ledger.LedgerCategoryRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawSource
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.ledger.LedgerCleaner
import com.nokchax.toy.common.ledger.category.resetTestCategories
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.time.ZoneId
import java.time.ZonedDateTime

/** 알림 원문을 보고 넣는 명령 */
@SpringBootTest
@ActiveProfiles("test")
class LedgerRawMessageCommandTest(
    @Autowired private val dispatcher: CommandDispatcher,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val rawMessageRepository: LedgerRawMessageRepository,
    @Autowired private val categoryRepository: LedgerCategoryRepository,
    @Autowired private val ledgerCleaner: LedgerCleaner,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    private val chatId = 100L

    @BeforeEach
    fun setUp() {
        ledgerCleaner.clear()
        categoryRepository.resetTestCategories(chatId)
    }

    private fun send(text: String) = dispatcher.reply(chatId, text)

    @Test
    fun `알림 원문은 상태로 거르고 본문을 한 줄로 보여 준다`() {
        rawMessageRepository.save(LedgerRawMessage(chatId, LedgerRawSource.NOTIFICATION, "신한카드", "신한카드 승인\n12,000원 스타벅스", "hash-1", ZonedDateTime.now()))

        assertThat(send("/lg raw").text).contains("📨 알림 원문 최근 1건", "신한카드 · PENDING", "신한카드 승인 12,000원 스타벅스")
        assertThat(send("/lg raw failed").text).contains("(FAILED) 최근 0건")
    }

    @Test
    fun `폰이 못 보낸 알림을 받은 시각 · 앱과 함께 넣고, 결제가 아니면 원문만 남는다`() {
        val added = send("/lg rawadd -at \"12-03 06:00\" -app SOL 출금 50,000원 110123456789 입출금(1234) 12.03 06:00")

        assertThat(added.text).contains("📨 원문을 넣었다옹", "12-03 06:00 SOL · IGNORED", "출금 50,000원")
        val raw = rawMessageRepository.findAll().single()
        assertThat(raw.sender).isEqualTo("SOL")
        // DB 에서 읽으면 JVM 시간대 (CI 는 UTC)
        val receivedAt = raw.receivedAt.withZoneSameInstant(ZoneId.of("Asia/Seoul"))
        assertThat(receivedAt.monthValue to receivedAt.hour).isEqualTo(12 to 6)
        assertThat(transactionRepository.count()).isZero()

        assertThat(send("/lg rawadd -at \"12-03 06:05\" -app SOL 출금 50,000원 110123456789 입출금(1234) 12.03 06:00").text).contains("같은 앱의 같은 알림을 10분 안에 이미 받았다옹")
        assertThat(send("/lg rawadd -at 어제 출금 1,000원").text).contains("받은 시각은")
        assertThat(send("/lg rawadd").text).startsWith("/ledger rawadd")
    }
}
