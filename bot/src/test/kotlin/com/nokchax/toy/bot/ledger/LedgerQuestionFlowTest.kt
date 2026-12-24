package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.reply
import com.nokchax.toy.bot.telegram.SendException
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.bot.telegram.stubSend
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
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
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@SpringBootTest
@ActiveProfiles("test")
class LedgerQuestionFlowTest(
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
    private val sentTexts = mutableListOf<String>()

    private val yesterday = LocalDate.now(ZoneId.of("Asia/Seoul")).minusDays(1).format(DateTimeFormatter.ofPattern("MM/dd"))

    private fun pay(amount: String, merchant: String = "스타벅스강남점", time: String = "12:34") = ingestService.payByCard(chatId, amount, "$yesterday $time", merchant)

    private fun cancelPayment(amount: String) = ingestService.ingestNotification(chatId, "card", "신한카드(1234)승인취소 홍*동 ${amount}원 $yesterday 13:00 스타벅스강남점")

    private fun questions() = questionRepository.findAll().sortedBy { it.id }

    private fun command(text: String) = commandDispatcher.reply(chatId, text)

    @BeforeEach
    fun setUp() {
        ledgerCleaner.clear()
        sender.stubSend { text, _ -> sentTexts += text }
    }

    @Test
    fun `결제가 생기면 질문을 보내고, 질문 메시지에 답장하면 그 결제에 답이 달린다`() {
        pay("12,500")
        pay("6,000", merchant = "GS25역삼점", time = "12:40")

        assertThat(questionDispatcher.sendDue()).isEqualTo(2)
        assertThat(sentTexts).hasSize(2)
        assertThat(sentTexts.first()).contains("스타벅스강남점 12,500원", "신한카드(1234)")

        val (first, second) = questions()
        assertThat(first.status).isEqualTo(LedgerQuestionStatus.ASKED)
        assertThat(questionDispatcher.sendDue()).isZero()

        val outcome = answerHandler.handle(chatId, first.telegramMessageId, "아아랑 샌드위치")
        assertThat(outcome.answered!!.id).isEqualTo(first.id)
        assertThat(outcome.reply).contains("아아랑 샌드위치")

        assertThat(answerHandler.handle(chatId, null, "삼각김밥").answered!!.id).isEqualTo(second.id)
        assertThat(questions().map { it.answerText }).containsExactly("아아랑 샌드위치", "삼각김밥")

        assertThat(answerHandler.handle(chatId, null, "안녕").answered).isNull()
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

    @Test
    fun `같은 가맹점의 최근 답은 버튼이 되고, 누르면 그 답이 달린다`() {
        pay("4,500")
        questionDispatcher.sendDue()
        answerHandler.handle(chatId, null, "아이스 아메리카노")

        pay("4,500", time = "15:00")
        val question = questions().last()

        val response = command("/lg pick ${question.id} 1")

        assertThat(response.text).contains("아이스 아메리카노")
        assertThat(questionRepository.findById(question.id).get().answerText).isEqualTo("아이스 아메리카노")
    }

    @Test
    fun `최근 답은 같은 글을 하나로 합쳐 최근 것부터 세 개까지 고를 수 있다`() {
        listOf("라떼", "쿠키", "빵", "빵", "차").forEachIndexed { index, answer ->
            pay("${index + 1},000", time = "10:0$index")
            questionDispatcher.sendDue()
            answerHandler.handle(chatId, null, answer)
        }
        pay("9,000", time = "11:00")
        val question = questions().last()

        assertThat(command("/lg pick ${question.id} 4").text).contains("그 선택지는 이제 없다옹")
        assertThat(questionRepository.findById(question.id).get().open).isTrue()

        command("/lg pick ${question.id} 3")
        assertThat(questionRepository.findById(question.id).get().answerText).isEqualTo("쿠키")
    }

    @Test
    fun `다른 채팅의 질문은 없는 질문이고, 이미 닫힌 질문에 답장하면 그렇다고 말한다`() {
        ingestService.payByCard(200L, "6,000", "$yesterday 12:40", "GS25역삼점")
        val others = questions().single()

        assertThat(command("/lg skip ${others.id}").text).contains("${others.id}번 질문이 없다옹")
        assertThat(command("/lg q").text).contains("최근 0건")

        pay("12,500")
        questionDispatcher.sendDue()
        val question = questions().last()
        command("/lg skip ${question.id}")
        assertThat(answerHandler.handle(chatId, question.telegramMessageId, "커피").reply).contains("이미 건너뛴 질문이다옹")
        assertThat(questions().map { it.answerText }).containsOnlyNulls()
    }

    @Test
    fun `건너뛰기 · 이 가게는 안 묻기`() {
        pay("1,500", merchant = "버스")
        pay("8,000", merchant = "김밥천국")
        val (bus, kimbap) = questions()

        assertThat(command("/lg skip ${kimbap.id}").text).contains("건너뜀")
        assertThat(command("/lg never ${bus.id}").text).contains("앞으로 묻지 않는다옹")

        pay("1,500", merchant = "버스", time = "18:00")
        assertThat(questions()).hasSize(2)
        assertThat(questionDispatcher.sendDue()).isZero()

        assertThat(command("/lg skip ${kimbap.id}").text).contains("이미 건너뛴 질문")
    }

    @Test
    fun `결제가 취소되면 질문을 닫는다`() {
        pay("12,500")
        ingestService.ingestNotification(chatId, "card", "신한카드(1234)승인취소 홍*동 12,500원 $yesterday 13:00 스타벅스강남점")

        assertThat(questions().single().status).isEqualTo(LedgerQuestionStatus.CANCELED)
        assertThat(questionDispatcher.sendDue()).isZero()
    }

    @Test
    fun `질문을 보내는 사이 결제가 취소되면 질문은 닫힌 채로 있고, 그 메시지에 답장하면 그렇다고 말한다`() {
        pay("12,500")
        sender.stubSend { _, _ -> cancelPayment("12,500") }

        questionDispatcher.sendDue()

        val question = questions().single()
        assertThat(question.status).isEqualTo(LedgerQuestionStatus.CANCELED)
        assertThat(answerHandler.handle(chatId, question.telegramMessageId, "커피").reply).contains("이미 결제가 취소된 질문이다옹")
    }

    @Test
    fun `질문을 보내는 사이 결제가 취소되고 봇도 막혔으면 건너뛴 질문이 아니라 취소된 질문으로 남는다`() {
        pay("12,500")
        sender.stubSend { _, _ ->
            cancelPayment("12,500")
            throw SendException("blocked", permanent = true)
        }

        questionDispatcher.sendDue()

        assertThat(questions().single().status).isEqualTo(LedgerQuestionStatus.CANCELED)
    }

    @Test
    fun `질문이 아닌 메시지에 답장한 글은 최근 질문의 답으로 기록하지 않고, 그냥 보낸 글은 기록한다`() {
        pay("12,500")
        questionDispatcher.sendDue()

        val outcome = answerHandler.handle(chatId, questions().single().telegramMessageId!! + 1, "커피")

        assertThat(outcome.answered).isNull()
        assertThat(outcome.reply).contains("답장한 메시지는 질문이 아니라서 답으로 기록하지 않았다옹")
        assertThat(questions().single().status).isEqualTo(LedgerQuestionStatus.ASKED)
        assertThat(questions().single().answerText).isNull()

        assertThat(answerHandler.handle(chatId, null, "커피").answered!!.id).isEqualTo(questions().single().id)
    }

    @Test
    fun `보내기가 잠깐 실패하면 나중에 다시 보내고, 봇이 막혔으면 건너뛴다`() {
        pay("12,500")
        sender.stubSend { _, _ -> throw SendException("timeout", permanent = false) }

        assertThat(questionDispatcher.sendDue()).isZero()
        val question = questions().single()
        assertThat(question.status).isEqualTo(LedgerQuestionStatus.WAITING)
        assertThat(question.askAt).isAfter(question.createdAt)

        pay("6,000", merchant = "GS25역삼점")
        sender.stubSend { _, _ -> throw SendException("blocked", permanent = true) }
        questionDispatcher.sendDue()
        assertThat(questions().last().status).isEqualTo(LedgerQuestionStatus.SKIPPED)
    }

    @Test
    fun `lg list 는 결제와 답, 취소를 뺀 합계를 보여준다`() {
        pay("12,500")
        pay("6,000", merchant = "GS25역삼점", time = "12:40")
        pay("3,000", merchant = "편의점", time = "12:50")
        questionDispatcher.sendDue()
        answerHandler.handle(chatId, questions().first().telegramMessageId, "아아랑 샌드위치")
        ingestService.ingestNotification(chatId, "card", "신한카드(1234)승인취소 홍*동 3,000원 $yesterday 13:00 편의점")

        val text = command("/lg list 30").text

        assertThat(text).contains("최근 30일 결제 2건 · 합계 18,500원")
        assertThat(text).contains("스타벅스강남점 12,500원 → 아아랑 샌드위치", "GS25역삼점 6,000원 → ❔", "편의점 3,000원 (취소)")
    }

    @Test
    fun `lg 는 답을 기다리는 결제를 보여준다`() {
        pay("12,500")

        assertThat(command("/lg").text).contains("답을 기다리는 결제 1건", "스타벅스강남점 12,500원")
    }
}
