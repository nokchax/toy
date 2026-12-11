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
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

@Service
class LedgerSummaryService(
    private val transactionRepository: LedgerTransactionRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val clock: Clock,
) {

    /** now 는 부르는 쪽이 넘긴다: 기본값(ZonedDateTime.now(clock))을 두면 트랜잭션 프록시를 거쳐 부를 때 clock 이 null 이라 실패했다 */
    @Transactional(readOnly = true)
    fun overview(chatId: Long, now: ZonedDateTime): Overview {
        val today = now.truncatedTo(ChronoUnit.DAYS)
        val tomorrow = today.plusDays(1)
        val weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val monthStart = today.withDayOfMonth(1)
        val prevMonthStart = monthStart.minusMonths(1)

        val all = live(chatId, prevMonthStart, tomorrow)
        fun between(from: ZonedDateTime, to: ZonedDateTime) = all.filter { !it.paidAt.isBefore(from) && it.paidAt.isBefore(to) }

        val month = between(monthStart, tomorrow)
        return Overview(
            today = Total.of(between(today, tomorrow)),
            week = Total.of(between(weekStart, tomorrow)),
            month = Total.of(month),
            previousMonthSoFar = Total.of(between(prevMonthStart, now.minusMonths(1))),
            categories = shares(month),
        )
    }

    @Transactional(readOnly = true)
    fun monthReport(chatId: Long, month: YearMonth, today: LocalDate): MonthReport {
        val from = startOf(month)
        val to = from.plusMonths(1)
        val all = live(chatId, from.minusMonths(1), to)
        val (current, previous) = all.partition { !it.paidAt.isBefore(from) }

        val days = if (YearMonth.from(today) == month) today.dayOfMonth else month.lengthOfMonth()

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

    @Transactional(readOnly = true)
    fun monthlyBreakdown(chatId: Long, last: YearMonth, count: Int): List<MonthBreakdown> {
        val first = last.minusMonths(count - 1L)
        val byMonth = live(chatId, startOf(first), startOf(last.plusMonths(1)))
            .groupBy { YearMonth.from(it.paidAt.withZoneSameInstant(clock.zone)) }
        return (0 until count).map { first.plusMonths(it.toLong()) }.map { month ->
            val list = byMonth[month].orEmpty()
            val groups = list.groupBy { (it.categoryMajor ?: UNCATEGORIZED) to it.categoryMinor }
                .map { (key, rows) -> CategoryAmount(key.first, key.second, Total.of(rows).amount, rows.size) }
            MonthBreakdown(month, Total.of(list), groups)
        }
    }

    @Transactional(readOnly = true)
    fun chatsWithPayments(month: YearMonth): List<Long> {
        val from = startOf(month)
        return transactionRepository.findChatIdsPaidBetween(from, from.plusMonths(1))
    }

    private fun live(chatId: Long, from: ZonedDateTime, to: ZonedDateTime) = transactionRepository.findAllByChatIdAndPaidAtGreaterThanEqualAndPaidAtLessThan(chatId, from, to).filter { !it.canceled }

    private fun startOf(month: YearMonth): ZonedDateTime = month.atDay(1).atStartOfDay(clock.zone)

    fun shares(list: List<LedgerTransaction>): List<CategoryShare> {
        fun List<LedgerTransaction>.sum() = sumOf { it.amountKrw!! }
        val byMajor = list.filter { it.amountKrw != null }.groupBy { it.categoryMajor ?: UNCATEGORIZED }
        val whole = byMajor.values.map { it.sum() }.positiveSum()
        return byMajor
            .map { (major, rows) ->
                CategoryShare(
                    major = major,
                    amount = rows.sum(),
                    ratio = ratio(rows.sum(), whole),
                    minors = rows.filter { it.categoryMinor != null }.groupBy { it.categoryMinor!! }
                        .map { (minor, minorRows) -> MinorShare(minor, minorRows.sum()) }
                        .sortedByDescending { it.amount },
                    refunded = rows.filter { it.refund }.sum().negate(),
                )
            }
            .sortedByDescending { it.amount }
    }

    private fun topMerchants(list: List<LedgerTransaction>): List<MerchantTotal> {
        val converted = list.filter { it.amountKrw != null }
        val names = merchantRepository.findAllById(converted.mapNotNull { it.merchantId }.toSet()).associate { it.id to it.displayName }
        return converted.groupBy { it.merchantId?.let { id -> names[id] } ?: UNKNOWN_MERCHANT }
            .filterNot { (_, rows) -> rows.any { it.refund } && rows.sumOf { it.amountKrw!! }.signum() <= 0 }
            .map { (name, rows) -> MerchantTotal(name, rows.sumOf { it.amountKrw!! }, rows.size) }
            .sortedByDescending { it.amount }
            .take(TOP_MERCHANTS)
    }

    companion object {
        const val UNCATEGORIZED = "미분류"

        fun Iterable<BigDecimal>.positiveSum(): BigDecimal = fold(BigDecimal.ZERO) { sum, amount -> sum + amount.max(BigDecimal.ZERO) }

        fun ratio(part: BigDecimal, whole: BigDecimal): Double = if (whole.signum() > 0) (part.toDouble() / whole.toDouble()).coerceIn(0.0, 1.0) else 0.0

        private const val UNKNOWN_MERCHANT = "(가맹점 모름)"
        private const val TOP_MERCHANTS = 5
    }
}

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
    val ratio: Double,
    val minors: List<MinorShare>,
    val refunded: BigDecimal,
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

data class MonthBreakdown(
    val month: YearMonth,
    val total: Total,
    val categories: List<CategoryAmount>,
)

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
