package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerItemSource
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestion
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.item.LedgerItemService
import com.nokchax.toy.common.ledger.item.NewItem
import com.nokchax.toy.common.ledger.question.LedgerQuestionService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.reset
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.math.BigDecimal
import java.time.ZonedDateTime

/** 같은 가게 · 같은 금액의 지난 결제가 늘 같은 품목이면 묻지 않고 그 품목으로 채운다 */
@SpringBootTest
@ActiveProfiles("test")
class LedgerHistoryFillFlowTest(
    @Autowired private val ingestService: LedgerIngestService,
    @Autowired private val questionDispatcher: LedgerQuestionDispatcher,
    @Autowired private val questionService: LedgerQuestionService,
    @Autowired private val itemService: LedgerItemService,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val rawMessageRepository: LedgerRawMessageRepository,
    @Autowired private val itemRepository: LedgerItemRepository,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    private val chatId = 100L
    private var nextMessageId = 500
    private val sentTexts = mutableListOf<String>()

    private val americano = NewItem("아이스 아메리카노", 1, BigDecimal("4500"), Category("식비", "카페"), null)
    private val latte = NewItem("카페라떼", 1, BigDecimal("4500"), Category("식비", "카페"), null)

    private fun pay(amount: String, time: String, merchant: String = "스타벅스강남점") = ingestService.ingestNotification(chatId, "card", "신한카드(1234)승인 홍*동 ${amount}원 11/29 $time $merchant")

    private fun questions() = questionRepository.findAll().sortedBy { it.id }

    private fun itemsOf(question: LedgerQuestion) = itemRepository.findAllByTransactionIdInOrderById(listOf(question.transactionId))

    /** 결제하고 질문에 답해 이 품목으로 해석한 것으로 둔다. 지난 품목으로 채워져 묻지 않았으면 사람이 이 품목으로 고친 것으로 둔다 */
    private fun paidAndAnswered(amount: String, time: String, answer: String, vararg items: NewItem) {
        pay(amount, time)
        questionDispatcher.sendDue()
        val question = questions().last()
        if (question.open) {
            questionService.answerQuestion(chatId, question.id, answer, ZonedDateTime.now())
            itemService.saveInterpretation(question.id, items.toList(), ZonedDateTime.now())
        } else {
            itemService.revise(chatId, question.transactionId, items.toList())
        }
    }

    @BeforeEach
    fun setUp() {
        itemRepository.deleteAll()
        questionRepository.deleteAll()
        transactionRepository.deleteAll()
        merchantRepository.deleteAll()
        rawMessageRepository.deleteAll()
        reset(sender)
        sentTexts.clear()
        `when`(sender.enabled).thenReturn(true)
        doAnswer {
            sentTexts.add(it.getArgument(1))
            nextMessageId++
        }.`when`(sender).send(anyLong(), anyString(), anyList(), anyBoolean())
    }

    @Test
    fun `같은 가게 · 같은 금액에서 늘 같은 품목이면 묻지 않고 채우고, 채운 메시지에 답장하면 고칠 수 있다`() {
        paidAndAnswered("4,500", "09:00", "아아 한 잔", americano)
        sentTexts.clear()

        pay("4,500", "10:00")

        assertThat(questionDispatcher.sendDue()).isZero()
        val filled = questions().last()
        assertThat(filled.status).isEqualTo(LedgerQuestionStatus.ANSWERED)
        assertThat(filled.answerText).isEqualTo("아아 한 잔")
        assertThat(filled.interpretedAt).isNotNull()
        assertThat(itemsOf(filled).map { it.name to it.source }).containsExactly("아이스 아메리카노" to LedgerItemSource.HISTORY)
        assertThat(transactionRepository.findById(filled.transactionId).orElseThrow().category).isEqualTo(itemsOf(filled).single().category)

        // 질문 대신 채웠다고 알리고, 그 메시지에 답장하면 품목 고치기로 이어진다
        assertThat(sentTexts.single()).contains("아이스 아메리카노", "늘 사던 걸로 채웠다옹")
        assertThat(questionService.answeredByMessage(chatId, filled.telegramMessageId!!)!!.id).isEqualTo(filled.id)

        // 해석할 답으로 다시 잡히지 않는다
        assertThat(itemService.pendingInterpretations()).isEmpty()
    }

    @Test
    fun `금액이 다르거나 지난 품목이 없으면 그대로 묻는다`() {
        paidAndAnswered("4,500", "09:00", "아아", americano)
        sentTexts.clear()

        pay("9,000", "10:00")
        pay("3,000", "11:00", merchant = "GS25역삼점")

        assertThat(questionDispatcher.sendDue()).isEqualTo(2)
        assertThat(questions().takeLast(2).map { it.status }).containsOnly(LedgerQuestionStatus.ASKED)
        assertThat(sentTexts).allSatisfy { assertThat(it).contains("뭘 샀는지") }
    }

    @Test
    fun `같은 금액이어도 지난번에 다른 걸 산 적이 있으면 묻는다`() {
        paidAndAnswered("4,500", "09:00", "아아", americano)
        // 두 번째는 아아로 채워졌지만 사람이 라떼로 고쳤다
        paidAndAnswered("4,500", "10:00", "라떼", latte)
        assertThat(itemsOf(questions().last()).map { it.name }).containsExactly("카페라떼")

        pay("4,500", "11:00")

        assertThat(questionDispatcher.sendDue()).isEqualTo(1)
        assertThat(questions().last().status).isEqualTo(LedgerQuestionStatus.ASKED)
        assertThat(itemsOf(questions().last())).isEmpty()
    }

    @Test
    fun `채운 결제를 다시 묻기로 하면 채우지 않고 묻는다`() {
        paidAndAnswered("4,500", "09:00", "아아", americano)
        pay("4,500", "10:00")
        assertThat(questionDispatcher.sendDue()).isZero()
        val filled = questions().last()

        questionService.reask(chatId, filled.transactionId, ZonedDateTime.now())

        assertThat(questionDispatcher.sendDue()).isEqualTo(1)
        assertThat(questionRepository.findById(filled.id).orElseThrow().status).isEqualTo(LedgerQuestionStatus.ASKED)
    }
}
