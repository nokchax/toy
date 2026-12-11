package com.nokchax.toy.web.web

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.ledger.query.LedgerQueryService
import com.nokchax.toy.common.ledger.summary.LedgerSummaryService
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import tools.jackson.databind.json.JsonMapper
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
        val today = LocalDate.now(clock)
        val current = YearMonth.from(today)
        val selected = month?.let { runCatching { YearMonth.parse(it) }.getOrNull() }?.takeIf { !it.isAfter(current) } ?: current
        val report = summaryService.monthReport(chatId, selected, today)

        val from = selected.atDay(1).atStartOfDay(clock.zone)
        val to = from.plusMonths(1)
        val transactions = queryService.transactions(chatId, from).filter { it.paidAt.isBefore(to) }
            .map { it.copy(paidAt = it.paidAt.withZoneSameInstant(clock.zone)) }
        val rows = transactions.map { LedgerRow.of(it) }

        model.addAttribute("title", "${selected.year}년 ${selected.monthValue}월")
        model.addAttribute("prevMonth", selected.minusMonths(1).toString())
        model.addAttribute("nextMonth", selected.plusMonths(1).takeIf { !it.isAfter(current) }?.toString())
        model.addAttribute("stats", MonthStats.of(report))
        val whole = ShareRow.whole(transactions)
        model.addAttribute("shares", ShareRow.untagged(transactions, whole))
        model.addAttribute("tagRows", TagRow.of(transactions, whole))
        model.addAttribute("tagStackStyle", TagRow.stackStyle(transactions, whole))
        model.addAttribute("calendar", LedgerCalendar.of(selected, transactions, today))
        val firstDays = DayGroup.of(rows.take(FIRST_ROWS))
        model.addAttribute("days", firstDays)
        model.addAttribute("moreDays", DayGroup.of(rows.drop(FIRST_ROWS), linkedBefore = firstDays.lastOrNull()?.date))
        model.addAttribute("moreCount", (rows.size - FIRST_ROWS).coerceAtLeast(0))
        val breakdown = summaryService.monthlyBreakdown(chatId, selected, MONTHS)
        model.addAttribute("months", MonthRow.of(breakdown, selected))
        val days = if (selected == current) today.dayOfMonth else selected.lengthOfMonth()
        model.addAttribute("statsData", JSON.writeValueAsString(StatsData.of(breakdown, days, StatsData.tagged(transactions), StatsData.refunded(transactions))))
        return "ledger"
    }

    companion object {
        private val JSON = JsonMapper.builder().build()
        private const val MONTHS = 6
        private const val FIRST_ROWS = 20
    }
}
