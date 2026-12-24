package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.reply
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.bot.telegram.stubSend
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.ledger.LedgerCleaner
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean

/** 결제마다 무엇을 샀는지 묻고 답을 받는다 */
@SpringBootTest
@ActiveProfiles("test")
class LedgerQuestionFlowTest(
    @Autowired private val ingestService: LedgerIngestService,
    @Autowired private val questionDispatcher: LedgerQuestionDispatcher,
    @Autowired private val answerHandler: LedgerAnswerHandler,
    @Autowired private val commandDispatcher: CommandDispatcher,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val ledgerCleaner: LedgerCleaner,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    private val chatId = 100L
    private val sentTexts = mutableListOf<String>()

    private fun pay(amount: String, merchant: String = "스타벅스강남점", time: String = "12:34") = ingestService.payByCard(chatId, amount, "$yesterday $time", merchant)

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
}
