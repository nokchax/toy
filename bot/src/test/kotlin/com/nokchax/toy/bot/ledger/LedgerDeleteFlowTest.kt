package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.reply
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.bot.telegram.stubSend
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.ledger.LedgerCleaner
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean

/** 결제가 아닌 알림을 거르고, 잘못 들어온 결제를 지우고 되돌린다 */
@SpringBootTest
@ActiveProfiles("test")
class LedgerDeleteFlowTest(
    @Autowired private val ingestService: LedgerIngestService,
    @Autowired private val questionDispatcher: LedgerQuestionDispatcher,
    @Autowired private val answerHandler: LedgerAnswerHandler,
    @Autowired private val commandDispatcher: CommandDispatcher,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val rawMessageRepository: LedgerRawMessageRepository,
    @Autowired private val ledgerCleaner: LedgerCleaner,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    private val chatId = 100L

    private fun pay(amount: String, merchant: String = "스타벅스강남점", time: String = "12:34") = ingestService.payByCard(chatId, amount, "$yesterday $time", merchant)

    private fun questions() = questionRepository.findAll().sortedBy { it.id }

    private fun command(text: String) = commandDispatcher.reply(chatId, text)

    @BeforeEach
    fun setUp() {
        ledgerCleaner.clear()
        sender.stubSend()
    }

    @Test
    fun `결제가 아닌 알림은 버튼이나 삭제해줘 답장으로 아예 지우고, 원문을 다시 처리해 되돌릴 수 있다`() {
        pay("2,026")
        questionDispatcher.sendDue()
        val question = questions().single()
        val transactionId = question.transactionId
        val rawId = transactionRepository.findById(transactionId).orElseThrow().rawMessageId!!

        val skipped = command("/lg skip ${question.id}")
        assertThat(skipped.buttons.flatten().map { it.callback }).contains("/lg del $transactionId")
        val asked = answerHandler.handle(chatId, question.telegramMessageId, "이거는 필요 없는건데 삭제해줘")
        assertThat(asked.reply).contains("아예 지울까옹", "되돌릴 수 있다옹")
        assertThat(asked.buttons.flatten().map { it.callback }).containsExactly("/lg delok $transactionId", "/lg items $transactionId")
        assertThat(transactionRepository.existsById(transactionId)).isTrue()

        val deleted = command("/lg delok $transactionId")
        assertThat(deleted.text).contains("지웠다옹")
        assertThat(deleted.buttons.flatten().single().callback).isEqualTo("/lg undel $rawId")
        assertThat(transactionRepository.findAll()).isEmpty()
        assertThat(questionRepository.findAll()).isEmpty()
        assertThat(rawMessageRepository.findById(rawId).orElseThrow().parseStatus).isEqualTo(LedgerParseStatus.DISMISSED)
        ingestService.reprocess(chatId)
        assertThat(transactionRepository.findAll()).isEmpty()

        assertThat(command("/lg undel $rawId").text).contains("되돌렸다옹")
        assertThat(transactionRepository.findAll().single().rawMessageId).isEqualTo(rawId)
        assertThat(questions()).hasSize(1)
        assertThat(command("/lg undel $rawId").text).contains("지운 결제가 아니다옹")
    }

    @Test
    fun `답장 없이 가게 이름과 함께 지워 달라고 하면 그 결제를 골라 보여 준다`() {
        pay("2,026", merchant = "정산서법인카")
        pay("4,500", merchant = "스타벅스강남점", time = "12:50")
        val target = transactionRepository.findAll().single { it.amount.compareTo(java.math.BigDecimal("2026")) == 0 }

        val picked = answerHandler.handle(chatId, null, "정산서는 결제 내역에서 취소로 보이고 있는데 아예 삭제하고 싶어")
        assertThat(picked.reply).contains("어떤 결제를 지울까옹")
        assertThat(picked.buttons.flatten().map { it.callback }).containsExactly("/lg del ${target.id}")
        assertThat(questions().map { it.answerText }).containsOnlyNulls()

        val fallback = answerHandler.handle(chatId, null, "편의점 지워줘")
        assertThat(fallback.reply).contains("\"편의점\"", "못 찾았다옹")
        assertThat(fallback.buttons.flatten()).hasSize(2)

        assertThat(RuleAnswerer.deleteWords("정산서는 결제 내역에서 취소로 보이고 있는데 아예 삭제하고 싶어")).containsExactly("정산서")
    }

    @Test
    fun `메신저 앱 알림은 결제로 만들지 않는다`() {
        ingestService.ingestNotification(chatId, "com.Slack", "공지: 법인카드 마감 안내. 미승인 건 지급이월. 마감기한 2026년 12월 3일")

        assertThat(transactionRepository.findAll()).isEmpty()
        assertThat(rawMessageRepository.findAll().single().parseStatus).isEqualTo(LedgerParseStatus.IGNORED)
    }
}
