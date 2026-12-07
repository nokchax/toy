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
import com.nokchax.toy.common.ledger.fx.FxRate
import com.nokchax.toy.common.ledger.fx.FxRateClient
import com.nokchax.toy.common.ledger.fx.LedgerFxService
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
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
    fun `원화 결제는 금액 그대로, 외화 결제는 받을 때 바로 결제일 환율로 환산한다`() {
        ingestService.ingestNotification(chatId, "card", "하나0*3*체크승인 김*현 21,000원11/29 17:13 쿠팡이츠")
        usd("5.50")

        val (krw, foreign) = transactionRepository.findAll().sortedBy { it.id }
        assertThat(krw.amountKrw).isEqualByComparingTo("21000")
        // 5.50 × 1334.9 = 7341.95 → 7,342원
        assertThat(foreign.amountKrw).isEqualByComparingTo("7342")
        assertThat(foreign.fxRate).isEqualByComparingTo("1334.9")
        assertThat(command("/lg list 30").text).contains("합계 28,342원 (외화 환산 포함)", "ANTHROPIC 5.5 USD (≈7,342원)")

        // 다시 할 것이 없다
        assertThat(fxJob.retryPending()).isZero()
    }

    @Test
    fun `같은 날짜 환율은 한 번만 묻는다`() {
        usd("5.50")
        usd("10.00", time = "18:00")

        assertThat(rates.calls).isEqualTo(1)
        assertThat(rateRepository.findAll().single().sourceDate).isEqualTo(LocalDate.of(2026, 11, 27))
    }

    @Test
    fun `환율 API 가 실패해도 결제는 저장하고, 환산 전으로 두었다가 bot 이 다시 한다`() {
        rates.fail = true
        usd("5.50")

        assertThat(transactionRepository.findAll().single().amountKrw).isNull()
        assertThat(command("/lg list 30").text).contains("합계 0원", "+ 5.5 USD (환산 전)")

        rates.fail = false
        assertThat(fxJob.retryPending()).isEqualTo(1)
        assertThat(transactionRepository.findAll().single().amountKrw).isEqualByComparingTo("7342")
    }

    @Test
    fun `수수료를 더한 환율`() {
        // 1334.9 × 1.015 = 1354.9235
        assertThat(LedgerFxService.withFee(BigDecimal("1334.9"), BigDecimal("0.015"))).isEqualByComparingTo("1354.9235")
        assertThat(LedgerFxService.withFee(BigDecimal("1334.9"), BigDecimal.ZERO)).isEqualByComparingTo("1334.9")
    }
}
