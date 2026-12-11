package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.ledger.summary.LedgerSummaryService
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
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime

@SpringBootTest
@ActiveProfiles("test")
class LedgerSummaryFlowTest(
    @Autowired private val summaryService: LedgerSummaryService,
    @Autowired private val reportJob: LedgerReportJob,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val itemRepository: LedgerItemRepository,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    private val chatId = 300L
    private val sent = mutableListOf<String>()

    @BeforeEach
    fun setUp() {
        itemRepository.deleteAll()
        questionRepository.deleteAll()
        transactionRepository.deleteAll()
        merchantRepository.deleteAll()
        reset(sender)
        sent.clear()
        `when`(sender.enabled).thenReturn(true)
        doAnswer {
            sent.add(it.getArgument(1))
            1
        }.`when`(sender).send(anyLong(), anyString(), anyList(), anyBoolean())
    }

    private fun pay(at: String, amount: String, merchant: String = "가게", category: Category? = null, currency: String = "KRW", canceled: Boolean = false, refund: Boolean = false) {
        val m = merchantRepository.findByChatIdAndRawName(chatId, merchant) ?: merchantRepository.save(LedgerMerchant(chatId, merchant, merchant))
        val tx = LedgerTransaction(chatId, null, m.id, LedgerTransactionSource.MANUAL, ZonedDateTime.parse(at), BigDecimal(amount), currency, null, 0, refund = refund)
        tx.categorize(category)
        if (canceled) tx.cancel(tx.paidAt.plusHours(1))
        transactionRepository.save(tx)
    }

    @Test
    fun `오늘 · 이번 주 · 이번 달과 지난달 같은 기간, 분류별 비중 (취소 빼고, 환산 전 외화는 따로)`() {
        pay("2026-11-29T10:00:00+09:00", "21000", "쿠팡이츠", Category("식비", "배달"))
        pay("2026-11-24T12:00:00+09:00", "9000", "김밥천국", Category("식비", "외식"))
        pay("2026-11-10T09:00:00+09:00", "13500", "넷플릭스", Category("구독"))
        pay("2026-11-05T09:00:00+09:00", "50000", "취소한 곳", canceled = true)
        pay("2026-11-03T09:00:00+09:00", "5.5", "ANTHROPIC", currency = "USD")
        pay("2026-10-20T12:00:00+09:00", "30000", "쿠팡이츠", Category("식비", "배달"))
        pay("2026-10-30T12:00:00+09:00", "99000", "지난달 뒤쪽")

        val overview = summaryService.overview(chatId, ZonedDateTime.parse("2026-11-29T18:00:00+09:00"))
        val text = LedgerSummaryFormats.overview(overview)

        assertThat(text).contains(
            "오늘 21,000원 (1건)",
            "이번 주 30,000원 (2건)",
            "이번 달 43,500원 (4건)",
            "지난달 같은 기간 30,000원 → +45% (13,500원 더)",
            "식비 30,000원 69% ███████",
            "  배달 21,000원 · 외식 9,000원",
            "구독 13,500원 31% ███",
            "환산 전 외화 결제 1건",
        )
        assertThat(LedgerSummaryFormats.headline(overview)).isEqualTo("📊 오늘 21,000원 · 이번 주 30,000원 · 이번 달 43,500원")
    }

    @Test
    fun `환급은 합계와 분류에서 빼고, 환급이 지출보다 큰 분류는 음수로 남는다`() {
        pay("2026-11-05T10:00:00+09:00", "30000", "김밥천국", Category("식비", "외식"))
        pay("2026-11-06T10:00:00+09:00", "10000", "지하철", Category("교통/차량", "대중교통"))
        pay("2026-11-11T11:08:00+09:00", "-39840", "K-패스", Category("교통/차량", "대중교통"), refund = true)

        val text = LedgerSummaryFormats.overview(summaryService.overview(chatId, ZonedDateTime.parse("2026-11-29T18:00:00+09:00")))

        assertThat(text).contains("이번 달 160원", "식비 30,000원 100%", "교통/차량 -29,840원 (환급 39,840원 뺌) 0%")
        val report = summaryService.monthReport(chatId, YearMonth.of(2026, 11), ZonedDateTime.parse("2026-11-29T18:00:00+09:00").toLocalDate())
        assertThat(report.total.amount).isEqualByComparingTo("160")
    }

    @Test
    fun `월 결산과 1일 자동 발송`() {
        pay("2025-03-02T12:00:00+09:00", "31000", "쿠팡이츠", Category("식비", "배달"))
        pay("2025-03-15T12:00:00+09:00", "31000", "쿠팡이츠", Category("식비", "외식"))
        pay("2025-03-20T12:00:00+09:00", "8000", "편의점", Category("식비", "간식/카페"))
        pay("2025-02-10T12:00:00+09:00", "50000", "마트", Category("식비", "식재료"))

        assertThat(reportJob.sendReports(YearMonth.of(2025, 3))).isEqualTo(1)

        assertThat(sent.single()).contains(
            "📅 2025년 3월 결산",
            "합계 70,000원 (3건) · 하루 평균 2,258원",
            "2월 50,000원 → +40% (20,000원 더)",
            "식비 70,000원 100% ██████████",
            "1. 쿠팡이츠 62,000원 (2건)",
            "2. 편의점 8,000원 (1건)",
        )

        assertThat(reportJob.sendReports(YearMonth.of(2025, 5))).isZero()
        assertThat(LedgerSummaryFormats.monthReport(summaryService.monthReport(chatId, YearMonth.of(2025, 5), LocalDate.of(2026, 11, 30)))).contains("결제가 없다옹")
    }

    @Test
    fun `이번 달 결산의 하루 평균은 부르는 쪽이 넘긴 오늘까지의 날 수로 낸다`() {
        pay("2025-03-02T12:00:00+09:00", "70000")

        assertThat(summaryService.monthReport(chatId, YearMonth.of(2025, 3), LocalDate.of(2025, 3, 10)).dailyAverage).isEqualByComparingTo("7000")
        assertThat(summaryService.monthReport(chatId, YearMonth.of(2025, 3), LocalDate.of(2025, 4, 1)).dailyAverage).isEqualByComparingTo("2258")
    }

    @Test
    fun `결산 달 고르기`() {
        val now = YearMonth.of(2026, 11)
        assertThat(LedgerHandler.parseMonth(null, now)).isEqualTo(now)
        assertThat(LedgerHandler.parseMonth("last", now)).isEqualTo(YearMonth.of(2026, 10))
        assertThat(LedgerHandler.parseMonth("2026-03", now)).isEqualTo(YearMonth.of(2026, 3))
        assertThat(LedgerHandler.parseMonth("12", now)).isEqualTo(YearMonth.of(2025, 12))
        assertThat(LedgerHandler.parseMonth("9", now)).isEqualTo(YearMonth.of(2026, 9))
        assertThat(LedgerHandler.parseMonth("abc", now)).isNull()
    }
}
