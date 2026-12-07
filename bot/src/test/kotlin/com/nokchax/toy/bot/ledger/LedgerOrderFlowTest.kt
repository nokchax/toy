package com.nokchax.toy.bot.ledger

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerCategoryRepository
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerOrderRepository
import com.nokchax.toy.common.domain.ledger.LedgerOrderSource
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.ledger.category.resetTestCategories
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.item.LedgerItemService
import com.nokchax.toy.common.ledger.item.NewItem
import com.nokchax.toy.common.ledger.item.PaymentInfo
import com.nokchax.toy.common.ledger.order.CollectedOrder
import com.nokchax.toy.common.ledger.order.LedgerOrderService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.reset
import org.mockito.Mockito.`when`
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.math.BigDecimal
import java.time.ZonedDateTime

/** 카드 결제 ↔ 주문내역 (금액 · 시각) 맞추기 → 품목 요약을 답으로 → bot 해석. 브라우저 없이 서비스만 */
@SpringBootTest
@ActiveProfiles("test")
class LedgerOrderFlowTest(
    @Autowired private val ingestService: LedgerIngestService,
    @Autowired private val orderService: LedgerOrderService,
    @Autowired private val interpretJob: LedgerInterpretJob,
    @Autowired private val answerHandler: LedgerAnswerHandler,
    @Autowired private val orderRepository: LedgerOrderRepository,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val rawMessageRepository: LedgerRawMessageRepository,
    @Autowired private val categoryRepository: LedgerCategoryRepository,
    @Autowired private val itemRepository: LedgerItemRepository,
    @Autowired private val itemService: LedgerItemService,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    @MockitoBean
    private lateinit var interpreter: AnswerInterpreter

    private val chatId = 100L

    @BeforeEach
    fun setUp() {
        orderRepository.deleteAll()
        itemRepository.deleteAll()
        questionRepository.deleteAll()
        transactionRepository.deleteAll()
        merchantRepository.deleteAll()
        rawMessageRepository.deleteAll()
        categoryRepository.resetTestCategories(chatId)
        reset(sender, interpreter)
        interpretJob.resume()
        `when`(interpreter.enabled).thenReturn(true)
    }

    private fun pay(): ZonedDateTime {
        ingestService.ingestNotification(chatId, "card", "신한카드(1234)승인 홍*동 20,560원(일시불)11/25 21:15 네이버페이")
        return transactionRepository.findAll().single().paidAt
    }

    private fun order(id: String, amount: String, paidAt: ZonedDateTime) = CollectedOrder(LedgerOrderSource.NAVERPAY, id, "컬리N마트", BigDecimal(amount), paidAt, "📦 네이버페이 컬리N마트: 갓구운 만전김 16개입 5,390원, 반숙란 10구 6,590원")

    @Test
    fun `원화 카드 결제는 결제 1분 뒤에 주문내역을 찾는다`() {
        val paidAt = pay()

        val transaction = transactionRepository.findAll().single()
        assertThat(transaction.orderLookupAt).isEqualTo(paidAt.plusMinutes(1))
        assertThat(orderService.due(chatId, paidAt)).isEmpty()
        assertThat(orderService.due(chatId, paidAt.plusMinutes(1)).single().amount).isEqualByComparingTo("20560")
    }

    @Test
    fun `금액이 같고 시각이 가장 가까운 주문을 고른다 (3분 넘게 차이 나거나 금액이 다르면 아님)`() {
        val paidAt = pay()
        val lookup = orderService.due(chatId, paidAt.plusHours(1)).single()

        val near = order("A", "20560", paidAt.plusSeconds(40))
        val far = order("B", "20560", paidAt.plusMinutes(10))
        val other = order("C", "20000", paidAt)
        assertThat(orderService.match(lookup, listOf(far, other, near))).isEqualTo(near)
        assertThat(orderService.match(lookup, listOf(far, other))).isNull()
    }

    @Test
    fun `맞추면 주문을 저장하고 품목 요약을 답으로 달아 질문을 보내지 않고, bot 이 품목으로 바꾼다`() {
        val paidAt = pay()
        val lookup = orderService.due(chatId, paidAt.plusHours(1)).single()
        val found = order("A", "20560", paidAt.plusSeconds(40))
        `when`(interpreter.interpret(any(PaymentInfo::class.java) ?: payment(), eq(found.summary) ?: found.summary, anyList()))
            .thenReturn(listOf(NewItem("갓구운 만전김 16개입", 1, BigDecimal("5390"), Category("식비", "식재료"), null)))

        orderService.found(lookup, found, paidAt.plusMinutes(1))

        val question = questionRepository.findAll().single()
        assertThat(question.status).isEqualTo(LedgerQuestionStatus.ANSWERED)
        assertThat(question.answerText).startsWith("📦 네이버페이 컬리N마트")
        assertThat(transactionRepository.findAll().single().orderLookupAt).isNull()
        assertThat(orderRepository.findAll().single().transactionId).isEqualTo(lookup.transactionId)
        // 거래처는 카드 알림의 "네이버페이" 대신 주문내역의 판매처
        val merchantId = transactionRepository.findAll().single().merchantId!!
        assertThat(merchantRepository.findById(merchantId).orElseThrow().displayName).isEqualTo("컬리N마트")

        // 이미 쓴 주문은 다른 결제와 다시 맞추지 않는다
        assertThat(orderService.unused(chatId, listOf(found, order("B", "1000", paidAt))).map { it.externalId }).containsExactly("B")

        assertThat(interpretJob.interpretPending()).isEqualTo(1)
        assertThat(itemRepository.findAll().single().name).isEqualTo("갓구운 만전김 16개입")
    }

    @Test
    fun `주문내역으로 채우면 새 메시지로 알리고, 그 메시지에 답장하면 말로 품목을 고친다`() {
        val paidAt = pay()
        val lookup = orderService.due(chatId, paidAt.plusHours(1)).single()
        val found = order("A", "20560", paidAt.plusSeconds(40))
        val kim = NewItem("갓구운 만전김 16개입", 1, BigDecimal("5390"), Category("식비", "식재료"), null)
        `when`(interpreter.interpret(any(PaymentInfo::class.java) ?: payment(), eq(found.summary) ?: found.summary, anyList())).thenReturn(listOf(kim))
        `when`(sender.enabled).thenReturn(true)
        val sent = mutableListOf<String>()
        doAnswer {
            sent.add(it.getArgument(1))
            777
        }.`when`(sender).send(anyLong(), anyString(), anyList(), anyBoolean())
        orderService.found(lookup, found, paidAt.plusMinutes(1))

        interpretJob.interpretPending()

        assertThat(sent.single()).contains("✅ 컬리N마트 20,560원", "→ 갓구운 만전김 16개입 5,390원 (식비 > 식재료)", "주문내역에서 채웠다옹")
        assertThat(questionRepository.findAll().single().telegramMessageId).isEqualTo(777)

        val request = "만전김은 간식이야"
        `when`(interpreter.revise(any(PaymentInfo::class.java) ?: payment(), anyList(), eq(request) ?: request, anyList()))
            .thenReturn(listOf(kim.copy(category = Category("식비", "간식/카페"))))

        val outcome = answerHandler.handle(chatId, 777, request)

        assertThat(outcome.reply).contains("고쳤다옹", "(식비 > 간식/카페)")
        assertThat(outcome.answeredText).contains("(식비 > 간식/카페)")
        assertThat(itemRepository.findAll().single().category).isEqualTo(Category("식비", "간식/카페"))
        assertThat(transactionRepository.findAll().single().category).isEqualTo(Category("식비", "간식/카페"))
    }

    @Test
    fun `주문내역으로 거래처를 바꾼 결제도 네이버페이 취소 알림으로 취소된다`() {
        val paidAt = pay()
        orderService.found(orderService.due(chatId, paidAt.plusHours(1)).single(), order("A", "20560", paidAt.plusSeconds(40)), paidAt.plusMinutes(1))

        ingestService.ingestNotification(chatId, "card", "신한카드(1234)승인취소 홍*동 20,560원 11/26 10:00 네이버페이")

        val transaction = transactionRepository.findAll().single()
        assertThat(transaction.canceledAt).isNotNull()
        assertThat(transaction.amount).isEqualByComparingTo("20560")
    }

    @Test
    fun `못 찾으면 1분 · 5분 · 30분에 다시 보고, 그래도 없으면 그만 (질문은 그대로)`() {
        val paidAt = pay()
        val now = paidAt.plusMinutes(1)

        orderService.missed(orderService.due(chatId, now).single(), now)
        assertThat(transactionRepository.findAll().single().orderLookupAt).isEqualTo(paidAt.plusMinutes(5))

        orderService.missed(orderService.due(chatId, paidAt.plusMinutes(5)).single(), paidAt.plusMinutes(5))
        assertThat(transactionRepository.findAll().single().orderLookupAt).isEqualTo(paidAt.plusMinutes(30))

        orderService.missed(orderService.due(chatId, paidAt.plusMinutes(30)).single(), paidAt.plusMinutes(30))
        val transaction = transactionRepository.findAll().single()
        assertThat(transaction.orderLookupAt).isNull()
        assertThat(transaction.orderLookupAttempts).isEqualTo(3)
        assertThat(questionRepository.findAll().single().open).isTrue()
    }

    @Test
    fun `찾아보는 사이 결제가 지워졌으면 오류 없이 경고만 남기고 건너뛴다`() {
        val paidAt = pay()
        val lookup = orderService.due(chatId, paidAt.plusMinutes(1)).single()
        itemService.delete(chatId, lookup.transactionId)
        val events = ListAppender<ILoggingEvent>().apply { start() }
        val logger = LoggerFactory.getLogger(LedgerOrderService::class.java) as Logger
        logger.addAppender(events)

        orderService.found(lookup, order("A", "20560", paidAt.plusSeconds(40)), paidAt.plusMinutes(1))
        orderService.missed(lookup, paidAt.plusMinutes(1))

        logger.detachAppender(events)
        assertThat(orderRepository.findAll()).isEmpty()
        assertThat(events.list.filter { it.formattedMessage.contains("결제가 지워져 건너뜀") }.map { it.level }).containsExactly(Level.WARN, Level.WARN)
    }

    private fun payment() = PaymentInfo("", BigDecimal.ZERO, "KRW", ZonedDateTime.now(), null)
}
