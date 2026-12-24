package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.reply
import com.nokchax.toy.bot.telegram.SendException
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

/** 질문을 보내기 전후로 결제가 취소되거나 보내기에 실패한다 */
@SpringBootTest
@ActiveProfiles("test")
class LedgerQuestionSendFlowTest(
    @Autowired private val ingestService: LedgerIngestService,
    @Autowired private val questionDispatcher: LedgerQuestionDispatcher,
    @Autowired private val answerHandler: LedgerAnswerHandler,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val ledgerCleaner: LedgerCleaner,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    private val chatId = 100L

    private fun pay(amount: String, merchant: String = "스타벅스강남점", time: String = "12:34") = ingestService.payByCard(chatId, amount, "$yesterday $time", merchant)

    private fun cancelPayment(amount: String) = ingestService.ingestNotification(chatId, "card", "신한카드(1234)승인취소 홍*동 ${amount}원 $yesterday 13:00 스타벅스강남점")

    private fun questions() = questionRepository.findAll().sortedBy { it.id }

    @BeforeEach
    fun setUp() {
        ledgerCleaner.clear()
        sender.stubSend()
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
}
