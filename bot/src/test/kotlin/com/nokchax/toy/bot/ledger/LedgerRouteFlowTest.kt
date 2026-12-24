package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.bot.telegram.stubSend
import com.nokchax.toy.common.domain.ledger.ChatDirection
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.ledger.LedgerCleaner
import com.nokchax.toy.common.ledger.chat.LedgerChatService
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

@SpringBootTest
@ActiveProfiles("test")
class LedgerRouteFlowTest(
    @Autowired private val ingestService: LedgerIngestService,
    @Autowired private val questionDispatcher: LedgerQuestionDispatcher,
    @Autowired private val answerHandler: LedgerAnswerHandler,
    @Autowired private val chatService: LedgerChatService,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val ledgerCleaner: LedgerCleaner,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    @MockitoBean
    private lateinit var router: MessageRouter

    @MockitoBean
    private lateinit var interpreter: AnswerInterpreter

    private val chatId = 100L
    private var seen: RouteContext? = null

    private val yesterday = LocalDate.now(ZoneId.of("Asia/Seoul")).minusDays(1).format(DateTimeFormatter.ofPattern("MM/dd"))

    private fun pay(amount: String, merchant: String, time: String) = ingestService.payByCard(chatId, amount, "$yesterday $time", merchant)

    private fun transactionOf(merchant: String) = transactionRepository.findAll().single { merchantRepository.findById(it.merchantId!!).orElseThrow().rawName == merchant }

    private val dummy = RouteContext("", ZonedDateTime.now(), null, null, emptyList(), emptyList(), emptyList())

    private fun routeTo(action: RouteAction, transactionId: Long? = null, questionId: Long? = null, reason: String = "테스트") {
        doAnswer {
            seen = it.getArgument(0)
            RouteDecision(action, questionId, transactionId, null, null, reason)
        }.`when`(router).route(any(RouteContext::class.java) ?: dummy)
    }

    @BeforeEach
    fun setUp() {
        ledgerCleaner.clear()
        sender.stubSend()
        `when`(router.enabled).thenReturn(true)
    }

    @Test
    fun `방금 것 은 최근 대화로 넘기고, Claude 가 고른 결제를 지울지 묻는다`() {
        pay("2,026", "정산서법인카", "15:06")
        pay("4,500", "스타벅스강남점", "15:31")
        val starbucks = transactionOf("스타벅스강남점")
        chatService.record(chatId, ChatDirection.OUT, "💳 스타벅스강남점 4,500원 뭘 샀는지 답장해줘라옹", telegramMessageId = 650, transactionId = starbucks.id)
        chatService.record(chatId, ChatDirection.IN, "방금 것 그냥 삭제해줘")
        routeTo(RouteAction.DELETE, transactionId = starbucks.id)

        val outcome = answerHandler.handle(chatId, null, "방금 것 그냥 삭제해줘")

        assertThat(outcome.reply).contains("스타벅스강남점", "아예 지울까옹")
        assertThat(outcome.buttons.flatten().map { it.callback }).containsExactly("/lg delok ${starbucks.id}", "/lg items ${starbucks.id}")
        val context = seen!!
        assertThat(context.recentPayments.map { it.merchant }).containsExactly("스타벅스강남점", "정산서법인카")
        assertThat(context.conversation.map { it.text }).containsExactly("💳 스타벅스강남점 4,500원 뭘 샀는지 답장해줘라옹")
        assertThat(context.conversation.single().transactionId).isEqualTo(starbucks.id)
        assertThat(transactionRepository.count()).isEqualTo(2)
    }

    @Test
    fun `답장한 봇 메시지를 대화 기록에서 찾아 넘긴다`() {
        pay("4,500", "스타벅스강남점", "15:31")
        val starbucks = transactionOf("스타벅스강남점")
        chatService.record(chatId, ChatDirection.OUT, "✅ 스타벅스강남점 4,500원 → 아이스 아메리카노", telegramMessageId = 651, transactionId = starbucks.id)
        routeTo(RouteAction.DELETE, transactionId = starbucks.id)

        answerHandler.handle(chatId, 651, "이거 지워줘")

        assertThat(seen!!.replyTo!!.transactionId).isEqualTo(starbucks.id)
        assertThat(seen!!.replyTo!!.text).contains("아이스 아메리카노")
    }

    @Test
    fun `Claude 가 고른 질문에 답을 단다`() {
        pay("4,500", "스타벅스강남점", "15:31")
        questionDispatcher.sendDue()
        val question = questionRepository.findAll().single()
        routeTo(RouteAction.ANSWER, questionId = question.id)

        val outcome = answerHandler.handle(chatId, null, "메뉴에서 삭제된 거 샀어")

        assertThat(outcome.answered!!.id).isEqualTo(question.id)
        assertThat(questionRepository.findAll().single().status).isEqualTo(LedgerQuestionStatus.ANSWERED)
        assertThat(questionRepository.findAll().single().answerText).isEqualTo("메뉴에서 삭제된 거 샀어")
    }

    @Test
    fun `답장이면 Claude 가 고른 질문과 상관없이 답장한 질문에만 답을 달고, 질문이 아닌 메시지면 달지 않는다`() {
        pay("4,500", "스타벅스강남점", "15:31")
        pay("2,026", "정산서법인카", "15:06")
        questionDispatcher.sendDue()
        val (replied, latest) = questionRepository.findAll().sortedBy { it.id }
        routeTo(RouteAction.ANSWER, questionId = latest.id)

        val ignored = answerHandler.handle(chatId, 651, "아아")
        assertThat(ignored.answered).isNull()
        assertThat(ignored.reply).contains("아무것도 바꾸지 않았다옹 (답장한 메시지가 답을 기다리는 질문이 아님)")
        assertThat(questionRepository.findAll().map { it.answerText }).containsOnlyNulls()

        assertThat(answerHandler.handle(chatId, replied.telegramMessageId, "아아").answered!!.id).isEqualTo(replied.id)
        assertThat(questionRepository.findById(latest.id).get().open).isTrue()
    }

    @Test
    fun `넘기지 않은 결제 id 는 쓰지 않고, 처리하지 못한 이유를 정리해 답한다`() {
        pay("4,500", "스타벅스강남점", "15:31")
        routeTo(RouteAction.DELETE, transactionId = 999_999)

        val outcome = answerHandler.handle(chatId, null, "그거 지워줘")

        assertThat(outcome.reply).contains("처리하지 못했다옹", "• 요청: \"그거 지워줘\"", "최근 결제 1개", "• 판단: 결제 지우기 — 테스트", "아무것도 바꾸지 않았다옹 (지울 결제를 정하지 못함)")
        assertThat(outcome.buttons).isEmpty()
        assertThat(transactionRepository.count()).isEqualTo(1)
    }

    @Test
    fun `알 수 없으면 Claude 가 적은 이유와 함께 처리하지 못했다고 답한다`() {
        routeTo(RouteAction.UNCLEAR, reason = "'방금 것' 이 가리키는 결제가 최근 대화에 없다")

        val outcome = answerHandler.handle(chatId, null, "방금 것 그냥 삭제해줘")

        assertThat(outcome.reply).contains(
            "🤔 처리하지 못했다옹",
            "• 판단: 알 수 없음 — '방금 것' 이 가리키는 결제가 최근 대화에 없다",
            "• 결과: 아무것도 바꾸지 않았다옹",
            "/lg list",
        )
    }

    @Test
    fun `Claude 를 부르지 못하면 규칙으로 처리한다`() {
        pay("4,500", "스타벅스강남점", "15:31")
        questionDispatcher.sendDue()
        doAnswer { throw InterpretException("연결 오류", retryable = true) }.`when`(router).route(any(RouteContext::class.java) ?: dummy)

        val outcome = answerHandler.handle(chatId, null, "아아")

        assertThat(outcome.answered).isNotNull()
        assertThat(questionRepository.findAll().single().answerText).isEqualTo("아아")
    }

    @Test
    fun `지울 결제를 찾아 달라면 가게 이름으로 골라 보여 주고, 없으면 그 이유를 말한다`() {
        pay("4,500", "스타벅스강남점", "15:31")
        pay("2,026", "정산서법인카", "15:06")
        fun findDelete(merchant: String?) = doAnswer { RouteDecision(RouteAction.FIND_DELETE, null, null, merchant, 90, "테스트") }.`when`(router).route(any(RouteContext::class.java) ?: dummy)

        findDelete("스타벅스")
        val found = answerHandler.handle(chatId, null, "스타벅스 지워줘")
        assertThat(found.reply).isEqualTo("🗑 어떤 결제를 지울까옹? (누르면 한 번 더 묻는다옹)")
        assertThat(found.buttons.flatten().map { it.callback }).containsExactly("/lg del ${transactionOf("스타벅스강남점").id}")

        findDelete("편의점")
        assertThat(answerHandler.handle(chatId, null, "편의점 지워줘").reply).contains("(최근 90일 결제 중 가게 이름에 \"편의점\" 이(가) 든 결제가 없음)")

        findDelete(null)
        assertThat(answerHandler.handle(chatId, null, "그거 지워줘").reply).contains("(찾을 가게 이름이 없음)")
    }

    @Test
    fun `답할 질문 · 고칠 결제를 정하지 못하거나 지출로 읽지 못하면 이유를 말하고, 합계는 요약을 보낸다`() {
        fun reply(action: RouteAction, questionId: Long? = null): String {
            routeTo(action, questionId = questionId)
            return answerHandler.handle(chatId, null, "글").reply
        }

        assertThat(reply(RouteAction.ANSWER, 99)).contains("(답할 질문 #99을(를) 답을 기다리는 질문에서 찾지 못함)")
        assertThat(reply(RouteAction.REVISE)).contains("(고칠 결제를 정하지 못함)")
        assertThat(reply(RouteAction.MANUAL)).contains("(지출로 읽지 못함 (금액이나 가게를 찾지 못함))")
        assertThat(reply(RouteAction.SUMMARY)).startsWith("📊 가계부 요약")
    }
}
