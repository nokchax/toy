package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.reply
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.bot.telegram.stubSend
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.ledger.LedgerCleaner
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean

/** 결제 목록과 답을 기다리는 결제를 본다 */
@SpringBootTest
@ActiveProfiles("test")
class LedgerQuestionListFlowTest(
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

    private fun pay(amount: String, merchant: String = "스타벅스강남점", time: String = "12:34") = ingestService.payByCard(chatId, amount, "$yesterday $time", merchant)

    private fun questions() = questionRepository.findAll().sortedBy { it.id }

    private fun command(text: String) = commandDispatcher.reply(chatId, text)

    @BeforeEach
    fun setUp() {
        ledgerCleaner.clear()
        sender.stubSend()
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
