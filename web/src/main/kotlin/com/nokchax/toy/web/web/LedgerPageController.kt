package com.nokchax.toy.web.web

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.function.toKoreanText
import com.nokchax.toy.common.function.toYearMonthOrNull
import com.nokchax.toy.common.function.today
import com.nokchax.toy.common.ledger.query.LedgerQueryService
import com.nokchax.toy.common.ledger.query.TransactionView
import com.nokchax.toy.common.ledger.summary.LedgerSummaryService
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth

@Controller
class LedgerPageController(
    private val summaryService: LedgerSummaryService,
    private val queryService: LedgerQueryService,
    private val calendarEvents: CalendarEvents,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @GetMapping("/ledger")
    fun ledger(@RequestParam(required = false) month: String?, model: Model): String {
        calendarEvents.prefetch()
        val today = clock.today()
        val selected = selectedMonth(month, today)
        val report = summaryService.monthReport(chatId, selected, today)
        val transactions = transactionsIn(selected)

        addMonthNavigation(model, selected, today)
        model.addAttribute("stats", MonthStats.of(report))
        addShares(model, transactions, report.total.amount)
        model.addAttribute("calendar", LedgerCalendar.of(selected, transactions, today))
        addPayments(model, transactions)
        addMonthlyStats(model, selected, transactions, today)
        return "ledger"
    }

    private fun selectedMonth(month: String?, today: LocalDate): YearMonth {
        val current = YearMonth.from(today)
        return month?.toYearMonthOrNull()?.takeIf { !it.isAfter(current) } ?: current
    }

    private fun transactionsIn(month: YearMonth): List<TransactionView> {
        val from = month.atDay(1).atStartOfDay(clock.zone)
        val to = from.plusMonths(1)
        return queryService.transactions(chatId, from)
            .filter { it.paidAt.isBefore(to) }
            .map { it.copy(paidAt = it.paidAt.withZoneSameInstant(clock.zone)) }
    }

    private fun addMonthNavigation(model: Model, selected: YearMonth, today: LocalDate) {
        val next = selected.plusMonths(1)
        model.addAttribute("title", selected.toKoreanText())
        model.addAttribute("prevMonth", selected.minusMonths(1).toString())
        model.addAttribute("nextMonth", next.takeIf { !it.isAfter(YearMonth.from(today)) }?.toString())
    }

    private fun addShares(model: Model, transactions: List<TransactionView>, monthTotal: BigDecimal) {
        model.addAttribute("shares", ShareRow.untagged(transactions, monthTotal))
        model.addAttribute("tagRows", TagRow.of(transactions, monthTotal))
        model.addAttribute("tagStackStyle", TagRow.stackStyle(transactions, monthTotal))
    }

    private fun addPayments(model: Model, transactions: List<TransactionView>) {
        val rows = transactions.map { LedgerRow.of(it) }
        val firstDays = DayGroup.of(rows.take(FIRST_ROWS))
        val moreRows = rows.drop(FIRST_ROWS)
        model.addAttribute("days", firstDays)
        model.addAttribute("moreDays", DayGroup.of(moreRows, linkedBefore = firstDays.lastOrNull()?.date))
        model.addAttribute("moreCount", moreRows.size)
    }

    private fun addMonthlyStats(model: Model, selected: YearMonth, transactions: List<TransactionView>, today: LocalDate) {
        val breakdown = summaryService.monthlyBreakdown(chatId, selected, MONTHS)
        val stats = StatsData.of(breakdown, daysSoFar(selected, today), StatsData.tagged(transactions))
        model.addAttribute("months", MonthRow.of(breakdown, selected))
        model.addAttribute("statsData", JSON.writeValueAsString(stats))
    }

    private fun daysSoFar(month: YearMonth, today: LocalDate): Int = if (month == YearMonth.from(today)) today.dayOfMonth else month.lengthOfMonth()

    companion object {
        private val JSON = JsonMapper.builder().build()
        private const val MONTHS = 6
        private const val FIRST_ROWS = 20
    }
}
