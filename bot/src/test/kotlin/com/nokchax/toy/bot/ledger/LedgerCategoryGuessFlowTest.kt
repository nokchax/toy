package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.reply
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.bot.telegram.stubSend
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerCategoryRepository
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.ledger.LedgerCleaner
import com.nokchax.toy.common.ledger.category.resetTestCategories
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.item.LedgerPaymentService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean

@SpringBootTest
@ActiveProfiles("test")
class LedgerCategoryGuessFlowTest(
    @Autowired private val ingestService: LedgerIngestService,
    @Autowired private val questionDispatcher: LedgerQuestionDispatcher,
    @Autowired private val guessJob: LedgerCategoryGuessJob,
    @Autowired private val paymentService: LedgerPaymentService,
    @Autowired private val commandDispatcher: CommandDispatcher,
    @Autowired private val ledgerCleaner: LedgerCleaner,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val categoryRepository: LedgerCategoryRepository,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    @MockitoBean
    private lateinit var interpreter: AnswerInterpreter

    private val chatId = 100L

    private fun pay(amount: String, time: String, merchant: String) = ingestService.payByCard(chatId, amount, time, merchant)

    private fun paymentOf(amount: Int) = transactionRepository.findAll().single { it.amount.toInt() == amount }

    @BeforeEach
    fun setUp() {
        ledgerCleaner.clear()
        categoryRepository.resetTestCategories(chatId)
        sender.stubSend()
        `when`(interpreter.enabled).thenReturn(true)
    }

    @Test
    fun `건너뛴 결제는 가게 이름으로 분류를 추정하고, 그 가게의 다음 결제는 처음부터 그 분류다`() {
        `when`(interpreter.guessCategory(eq("풍덕천주유소") ?: "", anyList())).thenReturn("교통/차량 > 주유")
        pay("6,000", "12/01 13:23", "풍덕천주유소")
        questionDispatcher.sendDue()
        val question = questionRepository.findAll().single()

        assertThat(guessJob.guessPending()).isZero()
        verify(interpreter, never()).guessCategory(anyString(), anyList())

        commandDispatcher.reply(chatId, "/lg skip ${question.id}")
        assertThat(guessJob.guessPending()).isEqualTo(1)
        assertThat(paymentOf(6000).category).isEqualTo(Category("교통/차량", "주유"))

        pay("50,000", "12/03 09:10", "풍덕천주유소")
        assertThat(paymentOf(50000).category).isEqualTo(Category("교통/차량", "주유"))
        assertThat(guessJob.guessPending()).isZero()
        verify(interpreter, times(1)).guessCategory(anyString(), anyList())

        paymentService.recategorize(chatId, paymentOf(50000).id, Category("교통/차량", "정비"))
        pay("30,000", "12/04 10:00", "풍덕천주유소")
        assertThat(paymentOf(30000).category).isEqualTo(Category("교통/차량", "정비"))
    }

    @Test
    fun `이름으로 알 수 없는 가게는 한 번만 묻고 분류 없이 둔다`() {
        `when`(interpreter.guessCategory(eq("홍길동") ?: "", anyList())).thenReturn(null)
        pay("10,000", "12/01 12:00", "홍길동")
        questionRepository.deleteAll()

        assertThat(guessJob.guessPending()).isZero()
        assertThat(guessJob.guessPending()).isZero()

        verify(interpreter, times(1)).guessCategory(anyString(), anyList())
        assertThat(paymentOf(10000).category).isNull()
        assertThat(merchantRepository.findAll().single().categoryGuessedAt).isNotNull()
    }
}
