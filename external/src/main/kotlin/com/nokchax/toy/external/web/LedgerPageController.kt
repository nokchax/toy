package com.nokchax.toy.external.web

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

/**
 * 가계부 화면 (읽기 전용): 한 달 합계 · 분류별 비중 (태그 줄 + 태그 안 붙은 분류 줄) · 달력 · 날짜별 결제 · 달마다 합계. 고치는 건 텔레그램에서 한다.
 * 템플릿에서 계산하지 않도록 보여 줄 글자 · 막대 너비를 여기서 만든다.
 */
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
        // 캘린더 탭으로 밀어 넘길 때 바로 보이게 이번 달 일정을 뒤에서 받아 둔다
        calendarEvents.prefetch()
        // 오늘은 요청마다 한 번만 읽는다 (자정 즈음에도 달력의 오늘과 하루 평균이 같은 날을 쓰게)
        val today = LocalDate.now(clock)
        val current = YearMonth.from(today)
        val selected = month?.let { runCatching { YearMonth.parse(it) }.getOrNull() }?.takeIf { !it.isAfter(current) } ?: current
        val report = summaryService.monthReport(chatId, selected, today)

        val from = selected.atDay(1).atStartOfDay(clock.zone)
        val to = from.plusMonths(1)
        // DB 에서 읽은 시각은 JVM 시간대로 온다. 날짜 묶기 · 시각 표시는 오늘(clock)과 같은 시간대로 맞춘다
        val transactions = queryService.transactions(chatId, from).filter { it.paidAt.isBefore(to) }
            .map { it.copy(paidAt = it.paidAt.withZoneSameInstant(clock.zone)) }
        val rows = transactions.map { LedgerRow.of(it) }

        model.addAttribute("title", "${selected.year}년 ${selected.monthValue}월")
        model.addAttribute("prevMonth", selected.minusMonths(1).toString())
        model.addAttribute("nextMonth", selected.plusMonths(1).takeIf { !it.isAfter(current) }?.toString())
        model.addAttribute("stats", MonthStats.of(report))
        // 분류 요약: 위에 태그 줄, 아래에 태그가 붙지 않은 결제만의 분류 줄. 비율 · 막대는 둘 다 이 달 합계 대비
        model.addAttribute("shares", ShareRow.untagged(transactions, report.total.amount))
        model.addAttribute("tagRows", TagRow.of(transactions, report.total.amount))
        model.addAttribute("tagStackStyle", TagRow.stackStyle(transactions, report.total.amount))
        model.addAttribute("calendar", LedgerCalendar.of(selected, transactions, today))
        val firstDays = DayGroup.of(rows.take(FIRST_ROWS))
        model.addAttribute("days", firstDays)
        // 한 날이 처음 목록과 "더 보기" 에 나뉘면 달력에서 갈 자리(id)는 앞쪽에만 둔다
        model.addAttribute("moreDays", DayGroup.of(rows.drop(FIRST_ROWS), linkedBefore = firstDays.lastOrNull()?.date))
        model.addAttribute("moreCount", (rows.size - FIRST_ROWS).coerceAtLeast(0))
        val breakdown = summaryService.monthlyBreakdown(chatId, selected, MONTHS)
        model.addAttribute("months", MonthRow.of(breakdown, selected))
        // 통계에서 뺄 분류를 고르면 브라우저(ledger.js)가 이것으로 다시 계산한다. 하루 평균은 MonthReport 와 같은 날 수로 나눈다
        val days = if (selected == current) today.dayOfMonth else selected.lengthOfMonth()
        model.addAttribute("statsData", JSON.writeValueAsString(StatsData.of(breakdown, days, StatsData.tagged(transactions))))
        return "ledger"
    }

    companion object {
        private val JSON = JsonMapper.builder().build()
        private const val MONTHS = 6

        /** 처음에 보여 줄 결제 수. 나머지는 "더 보기" 로 편다 */
        private const val FIRST_ROWS = 20
    }
}
