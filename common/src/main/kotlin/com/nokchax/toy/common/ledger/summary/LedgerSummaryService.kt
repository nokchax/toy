package com.nokchax.toy.common.ledger.summary

import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.DayOfWeek
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * 소비 요약 (6단계). 금액은 원화(외화는 결제일 환율로 환산한 금액)로 더하고 취소된 결제는 뺀다.
 * 분류는 결제의 대표 분류 기준이다 (/lg list 소계와 같다).
 */
@Service
class LedgerSummaryService(
    private val transactionRepository: LedgerTransactionRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val clock: Clock,
) {

    /**
     * 오늘 · 이번 주(월요일부터) · 이번 달, 지난달 같은 기간, 이번 달 분류별.
     * now 는 부르는 쪽이 넘긴다: 기본값(ZonedDateTime.now(clock))을 두면 트랜잭션 프록시를 거쳐 부를 때 clock 이 null 이라 실패했다
     */
    @Transactional(readOnly = true)
    fun overview(chatId: Long, now: ZonedDateTime): Overview {
        val today = now.truncatedTo(ChronoUnit.DAYS)
        val tomorrow = today.plusDays(1)
        val weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val monthStart = today.withDayOfMonth(1)
        val prevMonthStart = monthStart.minusMonths(1)

        // 지난달 시작은 이번 주 시작보다 항상 앞이다
        val all = live(transactionRepository.findAllByChatIdAndPaidAtGreaterThanEqualAndPaidAtLessThan(chatId, prevMonthStart, tomorrow))
        fun between(from: ZonedDateTime, to: ZonedDateTime) = all.filter { !it.paidAt.isBefore(from) && it.paidAt.isBefore(to) }

        val month = between(monthStart, tomorrow)
        return Overview(
            today = Total.of(between(today, tomorrow)),
            week = Total.of(between(weekStart, tomorrow)),
            month = Total.of(month),
            // 지난달 1일 ~ 지난달의 지금 (31일 → 30일처럼 없는 날은 그 달 마지막 날)
            previousMonthSoFar = Total.of(between(prevMonthStart, now.minusMonths(1))),
            categories = shares(month),
        )
    }

    /** 한 달 결산: 합계 · 지난달 대비 · 분류별 · 많이 쓴 곳 */
    @Transactional(readOnly = true)
    fun monthReport(chatId: Long, month: YearMonth): MonthReport {
        val from = month.atDay(1).atStartOfDay(clock.zone)
        val to = from.plusMonths(1)
        val all = live(transactionRepository.findAllByChatIdAndPaidAtGreaterThanEqualAndPaidAtLessThan(chatId, from.minusMonths(1), to))
        val (current, previous) = all.partition { !it.paidAt.isBefore(from) }

        // 이번 달이면 오늘까지 지난 날 수로 평균을 낸다
        val now = ZonedDateTime.now(clock)
        val days = if (YearMonth.from(now) == month) now.dayOfMonth else month.lengthOfMonth()

        val total = Total.of(current)
        return MonthReport(
            month = month,
            total = total,
            previous = Total.of(previous),
            dailyAverage = total.amount.divide(BigDecimal(days), 0, RoundingMode.HALF_UP),
            categories = shares(current),
            topMerchants = topMerchants(current),
        )
    }

    /**
     * last 까지 최근 count 달의 합계와 분류(대분류 · 소분류)별 금액 · 건수 (오래된 달부터). 결제가 없는 달은 0.
     * 웹에서 통계에서 뺄 분류를 고르면 브라우저가 이것으로 다시 계산한다.
     */
    @Transactional(readOnly = true)
    fun monthlyBreakdown(chatId: Long, last: YearMonth, count: Int): List<MonthBreakdown> {
        val first = last.minusMonths(count - 1L)
        val from = first.atDay(1).atStartOfDay(clock.zone)
        val to = last.plusMonths(1).atDay(1).atStartOfDay(clock.zone)
        val byMonth = live(transactionRepository.findAllByChatIdAndPaidAtGreaterThanEqualAndPaidAtLessThan(chatId, from, to))
            .groupBy { YearMonth.from(it.paidAt.withZoneSameInstant(clock.zone)) }
        return (0 until count).map { first.plusMonths(it.toLong()) }.map { month ->
            val list = byMonth[month].orEmpty()
            val groups = list.groupBy { (it.categoryMajor ?: UNCATEGORIZED) to it.categoryMinor }
                .map { (key, rows) -> CategoryAmount(key.first, key.second, Total.of(rows).amount, rows.size) }
            MonthBreakdown(month, Total.of(list), groups)
        }
    }

    /** 그 달에 결제가 있는 채팅 (월 결산 대상) */
    @Transactional(readOnly = true)
    fun chatsWithPayments(month: YearMonth): List<Long> {
        val from = month.atDay(1).atStartOfDay(clock.zone)
        return transactionRepository.findChatIdsPaidBetween(from, from.plusMonths(1))
    }

    private fun live(list: List<LedgerTransaction>) = list.filter { it.canceledAt == null }

    /** 대분류별 금액 · 비율 (원화 환산 전 결제는 뺀다). 태그 보고서도 쓴다 */
    fun shares(list: List<LedgerTransaction>): List<CategoryShare> {
        val converted = list.filter { it.amountKrw != null }
        val total = converted.sumOf { it.amountKrw!! }
        fun List<LedgerTransaction>.sum() = sumOf { it.amountKrw!! }
        return converted.groupBy { it.categoryMajor ?: UNCATEGORIZED }
            .map { (major, rows) ->
                CategoryShare(
                    major = major,
                    amount = rows.sum(),
                    ratio = ratio(rows.sum(), total),
                    minors = rows.filter { it.categoryMinor != null }.groupBy { it.categoryMinor!! }
                        .map { (minor, minorRows) -> MinorShare(minor, minorRows.sum()) }
                        .sortedByDescending { it.amount },
                )
            }
            .sortedByDescending { it.amount }
    }

    private fun topMerchants(list: List<LedgerTransaction>): List<MerchantTotal> {
        val converted = list.filter { it.amountKrw != null }
        val names = merchantRepository.findAllById(converted.mapNotNull { it.merchantId }.toSet()).associate { it.id to it.displayName }
        return converted.groupBy { it.merchantId?.let { id -> names[id] } ?: UNKNOWN_MERCHANT }
            .map { (name, rows) -> MerchantTotal(name, rows.sumOf { it.amountKrw!! }, rows.size) }
            .sortedByDescending { it.amount }
            .take(TOP_MERCHANTS)
    }

    private fun ratio(part: BigDecimal, total: BigDecimal): Double = if (total.signum() == 0) 0.0 else part.toDouble() / total.toDouble()

    companion object {
        const val UNCATEGORIZED = "미분류"
        private const val UNKNOWN_MERCHANT = "(가맹점 모름)"
        private const val TOP_MERCHANTS = 5
    }
}

/** 합계. unconverted: 아직 원화로 환산하지 못해 합계에서 빠진 외화 결제 수 */
data class Total(
    val amount: BigDecimal,
    val count: Int,
    val unconverted: Int,
) {
    companion object {
        fun of(list: List<LedgerTransaction>) = Total(
            amount = list.mapNotNull { it.amountKrw }.fold(BigDecimal.ZERO, BigDecimal::add),
            count = list.size,
            unconverted = list.count { it.amountKrw == null },
        )
    }
}

data class CategoryShare(
    val major: String,
    val amount: BigDecimal,
    /** 0.0 ~ 1.0 */
    val ratio: Double,
    val minors: List<MinorShare>,
)

data class MinorShare(
    val minor: String,
    val amount: BigDecimal,
)

data class MerchantTotal(
    val merchant: String,
    val amount: BigDecimal,
    val count: Int,
)

/** 한 달 합계와 분류별 금액 · 건수 (외화 환산 전 결제는 건수에만 든다) */
data class MonthBreakdown(
    val month: YearMonth,
    val total: Total,
    val categories: List<CategoryAmount>,
)

/** 분류 하나 (소분류가 없으면 minor null)의 금액 · 건수 */
data class CategoryAmount(
    val major: String,
    val minor: String?,
    val amount: BigDecimal,
    val count: Int,
)

data class Overview(
    val today: Total,
    val week: Total,
    val month: Total,
    val previousMonthSoFar: Total,
    val categories: List<CategoryShare>,
)

data class MonthReport(
    val month: YearMonth,
    val total: Total,
    val previous: Total,
    val dailyAverage: BigDecimal,
    val categories: List<CategoryShare>,
    val topMerchants: List<MerchantTotal>,
)
