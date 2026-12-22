package com.nokchax.toy.common.ledger.summary

import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.displayNamesOf
import com.nokchax.toy.common.function.monday
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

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
        val weekStart = today.toLocalDate().monday().atStartOfDay(now.zone)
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
            categories = CategoryShare.listOf(month),
        )
    }

    @Transactional(readOnly = true)
    fun monthReport(chatId: Long, month: YearMonth, today: LocalDate): MonthReport {
        val from = startOf(month)
        val to = from.plusMonths(1)
        val (current, previous) = live(chatId, from.minusMonths(1), to).partition { !it.paidAt.isBefore(from) }

        val total = Total.of(current)
        return MonthReport(
            month = month,
            total = total,
            previous = Total.of(previous),
            dailyAverage = total.amount.divide(BigDecimal(elapsedDays(month, today)), 0, RoundingMode.HALF_UP),
            categories = CategoryShare.listOf(current),
            topMerchants = topMerchants(current),
        )
    }

    @Transactional(readOnly = true)
    fun monthlyBreakdown(chatId: Long, last: YearMonth, count: Int): List<MonthBreakdown> {
        val first = last.minusMonths(count - 1L)
        val byMonth = live(chatId, startOf(first), startOf(last.plusMonths(1)))
            .groupBy { YearMonth.from(it.paidAt.withZoneSameInstant(clock.zone)) }
        return (0L until count).map { first.plusMonths(it) }.map { MonthBreakdown.of(it, byMonth[it].orEmpty()) }
    }

    @Transactional(readOnly = true)
    fun chatsWithPayments(month: YearMonth): List<Long> {
        val from = startOf(month)
        return transactionRepository.findChatIdsPaidBetween(from, from.plusMonths(1))
    }

    private fun live(chatId: Long, from: ZonedDateTime, to: ZonedDateTime) = transactionRepository.findAllByChatIdAndPaidAtGreaterThanEqualAndPaidAtLessThan(chatId, from, to).filter { !it.canceled }

    private fun startOf(month: YearMonth): ZonedDateTime = month.atDay(1).atStartOfDay(clock.zone)

    /** 이번 달이면 오늘까지, 지난 달이면 그 달의 모든 날 */
    private fun elapsedDays(month: YearMonth, today: LocalDate): Int = if (YearMonth.from(today) == month) today.dayOfMonth else month.lengthOfMonth()

    private fun topMerchants(list: List<LedgerTransaction>): List<MerchantTotal> {
        val converted = list.filter { it.amountKrw != null }
        val names = merchantRepository.displayNamesOf(converted)
        return converted.groupBy { it.merchantId?.let { id -> names[id] } ?: LedgerMerchant.UNKNOWN_NAME }
            .map { (name, rows) -> MerchantTotal(name, Total.of(rows).amount, rows.size) }
            .sortedByDescending { it.amount }
            .take(TOP_MERCHANTS)
    }

    companion object {
        const val UNCATEGORIZED = "미분류"
        private const val TOP_MERCHANTS = 5
    }
}
