package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.ledger.LedgerChatMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.reset
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean

/** 일반 글 → 상주 Claude 세션(가짜). 답은 그대로, 바꾸는 작업은 ▶ 실행 버튼, 못 쓰면 규칙으로 */
@SpringBootTest
@ActiveProfiles("test")
class LedgerAgentFlowTest(
    @Autowired private val ingestService: LedgerIngestService,
    @Autowired private val questionDispatcher: LedgerQuestionDispatcher,
    @Autowired private val answerHandler: LedgerAnswerHandler,
    @Autowired private val commandDispatcher: CommandDispatcher,
    @Autowired private val chatMessageRepository: LedgerChatMessageRepository,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val rawMessageRepository: LedgerRawMessageRepository,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    @MockitoBean
    private lateinit var agent: ClaudeAgent

    private val chatId = 100L
    private var nextMessageId = 800

    private fun pay(amount: String, merchant: String) = ingestService.ingestNotification(chatId, "card", "신한카드(1234)승인 홍*동 ${amount}원 11/30 15:31 $merchant")

    private fun command(text: String) = commandDispatcher.dispatch(BotRequest.parse(text, chatId)!!) as TextResponse

    @BeforeEach
    fun setUp() {
        chatMessageRepository.deleteAll()
        questionRepository.deleteAll()
        transactionRepository.deleteAll()
        merchantRepository.deleteAll()
        rawMessageRepository.deleteAll()
        reset(sender, agent)
        `when`(sender.enabled).thenReturn(true)
        `when`(agent.enabled).thenReturn(true)
        doAnswer { nextMessageId++ }.`when`(sender).send(anyLong(), anyString(), anyList(), anyBoolean())
    }

    @Test
    fun `세션의 답을 그대로 보내고, 세션에 넘기는 글에 시각 · 답장한 질문 · 결제 id 를 붙인다`() {
        pay("4,500", "스타벅스강남점")
        questionDispatcher.sendDue()
        val question = questionRepository.findAll().single()
        `when`(agent.chat(eq(chatId), anyString())).thenReturn(AgentReply("ok", text = "스타벅스 질문에 답을 달았다옹"))

        val outcome = answerHandler.handle(chatId, question.telegramMessageId, "아아")

        assertThat(outcome.reply).isEqualTo("스타벅스 질문에 답을 달았다옹")
        val message = answerHandler.agentMessage(chatId, question.telegramMessageId, "아아")
        assertThat(message).containsPattern("\\[지금] \\d{4}-\\d{2}-\\d{2}\\([월화수목금토일]\\) \\d{2}:\\d{2}").contains("[답장한 봇 메시지] (질문 #${question.id} · 결제 #${question.transactionId})", "스타벅스강남점", "[글] 아아")
        assertThat(message).doesNotContain("[답을 기다리는 질문]")
        // 답장 없이 보낸 글에는 답을 기다리는 질문을 함께 넘긴다 ("기름값" 을 새 지출로 보지 않게)
        assertThat(answerHandler.agentMessage(chatId, null, "아아"))
            .contains("[답을 기다리는 질문] 질문 #${question.id} · 결제 #${question.transactionId} · 11-30 15:31 스타벅스강남점 4,500원", "[글] 아아")
        // 세션이 처리했으니 규칙으로 답을 달지 않는다
        assertThat(questionRepository.findAll().single().answerText).isNull()
    }

    @Test
    fun `세션이 바꾸는 작업을 하려 하면 대상과 함께 실행할지 묻고, 버튼으로 결정을 넘긴다`() {
        pay("81,580", "남부건어물")
        val payment = transactionRepository.findAll().single()
        `when`(agent.chat(eq(chatId), anyString())).thenReturn(
            AgentReply("confirm", confirmId = "fda23f03", tool = "ledger_delete_transaction", input = mapOf("transactionId" to payment.id.toInt())),
        )
        `when`(agent.confirm(chatId, "fda23f03", false)).thenReturn(AgentReply("ok", text = "지우지 않았다옹"))

        val outcome = answerHandler.handle(chatId, null, "남부 건어물 지워줘")

        assertThat(outcome.reply).contains("🔐 이렇게 할까옹?", "결제 아예 지우기", "결제 #${payment.id} ✅ 남부건어물 81,580원")
        assertThat(outcome.buttons.flatten().map { it.callback }).containsExactly("/lg agentok fda23f03", "/lg agentno fda23f03")
        assertThat(command("/lg agentno fda23f03").text).isEqualTo("지우지 않았다옹")
        verify(agent).confirm(chatId, "fda23f03", false)
        assertThat(transactionRepository.count()).isEqualTo(1)
    }

    @Test
    fun `세션을 쓸 수 없으면 규칙으로 처리한다`() {
        pay("4,500", "스타벅스강남점")
        questionDispatcher.sendDue()
        `when`(agent.chat(eq(chatId), anyString())).thenReturn(null)

        val outcome = answerHandler.handle(chatId, null, "아아")

        assertThat(outcome.answered).isNotNull()
        assertThat(questionRepository.findAll().single().answerText).isEqualTo("아아")
    }
}
