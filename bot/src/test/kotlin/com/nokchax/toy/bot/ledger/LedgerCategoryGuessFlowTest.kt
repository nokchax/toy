package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerCategoryRepository
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.ledger.category.resetTestCategories
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.item.LedgerItemService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.never
import org.mockito.Mockito.reset
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean

/** 가게별 분류 기억과, 아무도 분류하지 않은 결제의 가게 이름 추정 */
@SpringBootTest
@ActiveProfiles("test")
class LedgerCategoryGuessFlowTest(
    @Autowired private val ingestService: LedgerIngestService,
    @Autowired private val questionDispatcher: LedgerQuestionDispatcher,
    @Autowired private val guessJob: LedgerCategoryGuessJob,
    @Autowired private val itemService: LedgerItemService,
    @Autowired private val commandDispatcher: CommandDispatcher,
    @Autowired private val itemRepository: LedgerItemRepository,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val rawMessageRepository: LedgerRawMessageRepository,
    @Autowired private val categoryRepository: LedgerCategoryRepository,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    @MockitoBean
    private lateinit var interpreter: AnswerInterpreter

    private val chatId = 100L
    private var nextMessageId = 900

    private fun pay(amount: String, time: String, merchant: String) = ingestService.ingestNotification(chatId, "card", "신한카드(1234)승인 홍*동 ${amount}원 $time $merchant")

    private fun paymentOf(amount: Int) = transactionRepository.findAll().single { it.amount.toInt() == amount }

    @BeforeEach
    fun setUp() {
        itemRepository.deleteAll()
        questionRepository.deleteAll()
        transactionRepository.deleteAll()
        merchantRepository.deleteAll()
        rawMessageRepository.deleteAll()
        categoryRepository.resetTestCategories(chatId)
        reset(sender, interpreter)
        `when`(sender.enabled).thenReturn(true)
        `when`(interpreter.enabled).thenReturn(true)
        doAnswer { nextMessageId++ }.`when`(sender).send(anyLong(), anyString(), anyList(), anyBoolean())
    }

    @Test
    fun `건너뛴 결제는 가게 이름으로 분류를 추정하고, 그 가게의 다음 결제는 처음부터 그 분류다`() {
        `when`(interpreter.guessCategory(eq("풍덕천주유소") ?: "", anyList())).thenReturn("교통/차량 > 주유")
        pay("6,000", "12/01 13:23", "풍덕천주유소")
        questionDispatcher.sendDue()
        val question = questionRepository.findAll().single()

        // 답을 기다리는 동안은 추정하지 않는다
        assertThat(guessJob.guessPending()).isZero()
        verify(interpreter, never()).guessCategory(anyString(), anyList())

        commandDispatcher.dispatch(BotRequest.parse("/lg skip ${question.id}", chatId)!!)
        assertThat(guessJob.guessPending()).isEqualTo(1)
        assertThat(paymentOf(6000).category).isEqualTo(Category("교통/차량", "주유"))

        pay("50,000", "12/03 09:10", "풍덕천주유소")
        assertThat(paymentOf(50000).category).isEqualTo(Category("교통/차량", "주유"))
        assertThat(guessJob.guessPending()).isZero()
        verify(interpreter, times(1)).guessCategory(anyString(), anyList())

        // 사람이 고치면 그 분류를 기억한다
        itemService.recategorize(chatId, paymentOf(50000).id, Category("교통/차량", "정비"))
        pay("30,000", "12/04 10:00", "풍덕천주유소")
        assertThat(paymentOf(30000).category).isEqualTo(Category("교통/차량", "정비"))
    }

    @Test
    fun `이름으로 알 수 없는 가게는 한 번만 묻고 분류 없이 둔다`() {
        `when`(interpreter.guessCategory(eq("홍길동") ?: "", anyList())).thenReturn(null)
        pay("10,000", "12/01 12:00", "홍길동")
        // 안 묻는 가게처럼 질문이 없는 결제
        questionRepository.deleteAll()

        assertThat(guessJob.guessPending()).isZero()
        assertThat(guessJob.guessPending()).isZero()

        verify(interpreter, times(1)).guessCategory(anyString(), anyList())
        assertThat(paymentOf(10000).category).isNull()
        assertThat(merchantRepository.findAll().single().categoryGuessedAt).isNotNull()
    }
}
