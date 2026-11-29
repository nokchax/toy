package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.ledger.LedgerFxRateRepository
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.ledger.LedgerFxService
import com.nokchax.toy.common.ledger.LedgerIngestService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.math.BigDecimal
import java.time.LocalDate

/** 외화 결제 → 결제일 환율로 원화 환산 → 합계 · 소계에 포함. 환율 API 는 가짜 */
@SpringBootTest
@ActiveProfiles("test")
@Import(LedgerFxFlowTest.FakeRates::class)
class LedgerFxFlowTest(
    @Autowired private val ingestService: LedgerIngestService,
    @Autowired private val fxJob: LedgerFxJob,
    @Autowired private val fxService: LedgerFxService,
    @Autowired private val rates: FakeFxRateClient,
    @Autowired private val commandDispatcher: CommandDispatcher,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val rateRepository: LedgerFxRateRepository,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val itemRepository: LedgerItemRepository,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val rawMessageRepository: LedgerRawMessageRepository,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    private val chatId = 100L

    /** 날짜별로 정해 둔 환율을 돌려주고, 몇 번 불렸는지 센다 */
    class FakeFxRateClient : FxRateClient {
        var calls = 0
        var fail = false

        override fun rate(currency: String, date: LocalDate): FxRate {
            calls++
            check(!fail) { "환율 API 503" }
            // 일요일(11-29)이면 금요일(11-27) 환율
            return FxRate(BigDecimal("1334.9"), LocalDate.of(2026, 11, 27))
        }
    }

    @TestConfiguration
    class FakeRates {
        @Bean
        @Primary
        fun fakeFxRateClient() = FakeFxRateClient()
    }

    @BeforeEach
    fun setUp() {
        itemRepository.deleteAll()
        questionRepository.deleteAll()
        transactionRepository.deleteAll()
        merchantRepository.deleteAll()
        rawMessageRepository.deleteAll()
        rateRepository.deleteAll()
        rates.calls = 0
        rates.fail = false
    }

    private fun usd(amount: String, time: String = "17:36") = ingestService.ingestNotification(chatId, "card", "신한(6058)해외승인 김*현 $amount 달러 (US)11/29 $time ANTHROPIC 누적579,045원")

    private fun command(text: String) = commandDispatcher.dispatch(BotRequest.parse(text, chatId)!!) as TextResponse

    @Test
    fun `원화 결제는 바로 원화 금액이 있고, 외화는 결제일 환율로 환산한다`() {
        ingestService.ingestNotification(chatId, "card", "하나0*3*체크승인 김*현 21,000원11/29 17:13 쿠팡이츠")
        usd("5.50")

        val (krw, foreign) = transactionRepository.findAll().sortedBy { it.id }
        assertThat(krw.amountKrw).isEqualByComparingTo("21000")
        assertThat(foreign.amountKrw).isNull()

        assertThat(fxJob.convertPending()).isEqualTo(1)

        val converted = transactionRepository.findById(foreign.id).get()
        // 5.50 × 1334.9 = 7341.95 → 7,342원
        assertThat(converted.amountKrw).isEqualByComparingTo("7342")
        assertThat(converted.fxRate).isEqualByComparingTo("1334.9")
        assertThat(command("/lg list 30").text).contains("합계 28,342원 (외화 환산 포함)", "ANTHROPIC 5.5 USD (≈7,342원)")
    }

    @Test
    fun `같은 날짜 환율은 한 번만 묻는다`() {
        usd("5.50")
        usd("10.00", time = "18:00")

        fxJob.convertPending()

        assertThat(rates.calls).isEqualTo(1)
        assertThat(rateRepository.findAll().single().sourceDate).isEqualTo(LocalDate.of(2026, 11, 27))
    }

    @Test
    fun `환율 API 가 실패하면 환산 전으로 두고 다음에 다시 한다`() {
        usd("5.50")
        rates.fail = true

        assertThat(fxJob.convertPending()).isZero()
        assertThat(command("/lg list 30").text).contains("합계 0원", "+ 5.5 USD (환산 전)")

        rates.fail = false
        assertThat(fxJob.convertPending()).isEqualTo(1)
    }

    @Test
    fun `수수료를 더해 환산한다`() {
        usd("10.00")
        val id = transactionRepository.findAll().single().id

        fxService.convert(id, BigDecimal("1334.9"), BigDecimal("0.015"))

        // 1334.9 × 1.015 = 1354.9235 → 10 USD = 13,549원
        assertThat(transactionRepository.findById(id).get().amountKrw).isEqualByComparingTo("13549")
    }
}
