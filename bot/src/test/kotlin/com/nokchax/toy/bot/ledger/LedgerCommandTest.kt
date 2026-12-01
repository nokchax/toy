package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawSource
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.math.BigDecimal
import java.time.ZonedDateTime

/** MCP 도구와 짝인 가계부 명령: 취소 표시 · 되돌리기, 다시 묻기, 질문 · 원문 목록 */
@SpringBootTest
@ActiveProfiles("test")
class LedgerCommandTest(
    @Autowired private val dispatcher: CommandDispatcher,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val itemRepository: LedgerItemRepository,
    @Autowired private val rawMessageRepository: LedgerRawMessageRepository,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    private val chatId = 100L

    @BeforeEach
    fun setUp() {
        itemRepository.deleteAll()
        questionRepository.deleteAll()
        transactionRepository.deleteAll()
        merchantRepository.deleteAll()
        rawMessageRepository.deleteAll()
    }

    private fun send(text: String) = dispatcher.dispatch(BotRequest.parse(text, chatId)!!) as TextResponse

    private fun payment(): Long {
        val merchant = merchantRepository.save(LedgerMerchant(chatId, "김밥천국", "김밥천국"))
        return transactionRepository.save(LedgerTransaction(chatId, null, merchant.id, LedgerTransactionSource.MANUAL, ZonedDateTime.now(), BigDecimal("9000"), "KRW", null, 0)).id
    }

    @Test
    fun `취소로 표시하고 되돌리고, 다시 물으면 질문 목록에 나온다`() {
        val id = payment()

        val canceled = send("/lg cancel $id")
        assertThat(canceled.text).contains("김밥천국", "취소로 표시했다옹")
        assertThat(canceled.buttons.flatten().map { it.callback }).containsExactly("/lg uncancel $id")
        assertThat(transactionRepository.findById(id).orElseThrow().canceledAt).isNotNull()

        assertThat(send("/lg uncancel $id").text).contains("취소를 되돌렸다옹")
        assertThat(transactionRepository.findById(id).orElseThrow().canceledAt).isNull()

        assertThat(send("/lg reask $id").text).contains("김밥천국 9,000원 다시 묻는다옹")
        assertThat(send("/lg q").text).contains("❓ 질문 최근 1건", "김밥천국 9,000원 · WAITING")
        assertThat(send("/lg q answered").text).contains("(ANSWERED) 최근 0건", "없다옹")
        assertThat(send("/lg q 모름").text).startsWith("/ledger q [")
    }

    @Test
    fun `알림 원문은 상태로 거르고 본문을 한 줄로 보여 준다`() {
        rawMessageRepository.save(LedgerRawMessage(chatId, LedgerRawSource.NOTIFICATION, "신한카드", "신한카드 승인\n12,000원 스타벅스", "hash-1", ZonedDateTime.now()))

        assertThat(send("/lg raw").text).contains("📨 알림 원문 최근 1건", "신한카드 · PENDING", "신한카드 승인 12,000원 스타벅스")
        assertThat(send("/lg raw failed").text).contains("(FAILED) 최근 0건")
    }

    @Test
    fun `직접 기록은 키가 없으면 이유를 말한다`() {
        assertThat(send("/lg add 점심 김치찌개 9000원").text).contains("Anthropic API 키가 필요하다옹")
        assertThat(send("/lg add").text).startsWith("/ledger add <글>")
    }
}
