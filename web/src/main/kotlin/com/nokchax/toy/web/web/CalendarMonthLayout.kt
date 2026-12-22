package com.nokchax.toy.web.web

import com.nokchax.toy.common.calendar.CalendarEventView
import com.nokchax.toy.common.calendar.HolidayKind
import com.nokchax.toy.common.function.toKoreanText
import java.time.LocalDate
import java.time.YearMonth

/** 일정을 달력 칸과 날짜별 목록에 나눠 담는다 */
class CalendarMonthLayout(private val month: YearMonth, events: List<CalendarEventView>, private val today: LocalDate) {
    private val days = CalendarGrid.days(month)
    private val spans = events.filter { it.holiday == null }
        .map { EventSpan.of(it) }
        .sortedWith(compareBy({ !it.allDay }, { it.start }))
    private val spansByDay = days.associateWith { day -> spans.filter { it.covers(day) } }
    private val holidaysByDay = holidaysByDay(events)
    private val agendaByDay = agendaByDay()

    fun toCalendarMonth(): CalendarMonth {
        val (pastDays, upcomingDays) = agendaByDay.keys.partition { it.isBefore(today) }
        return CalendarMonth(
            weekdays = CalendarGrid.WEEKDAYS,
            weeks = days.map { dayCell(it) }.chunked(CalendarGrid.DAYS_PER_WEEK),
            upcoming = upcomingDays.map { agendaDay(it) },
            pastNewestFirst = pastDays.reversed().map { agendaDay(it) },
            count = spans.count { it.touches(month) },
        )
    }

    private fun holidaysByDay(events: List<CalendarEventView>): Map<LocalDate, List<CalendarEventView>> {
        val holidays = events.filter { it.holiday != null }.map { EventSpan.of(it) }.sortedBy { it.event.holiday }
        return days.associateWith { day -> holidays.filter { it.covers(day) }.map { it.event } }
    }

    /** 이 달에서 일정이나 공휴일이 있는 날만 */
    private fun agendaByDay(): Map<LocalDate, List<EventSpan>> {
        val spansByAgendaDay = spans.groupBy { it.agendaDayIn(month, today) }
        return days.filter { inMonth(it) }
            .associateWith { spansByAgendaDay[it].orEmpty() }
            .filter { (day, spans) -> spans.isNotEmpty() || holidaysOn(day).isNotEmpty() }
    }

    private fun dayCell(day: LocalDate): DayCell {
        val titles = spansOn(day).map { it.event.title }
        val holiday = holidaysOn(day).firstOrNull()
        return DayCell(
            day = day.dayOfMonth,
            anchor = anchor(day),
            href = href(day),
            inMonth = inMonth(day),
            today = day == today,
            weekday = CalendarGrid.weekdayClass(day, hasPublicHoliday(day)),
            titles = titles.take(CELL_TITLES),
            more = (titles.size - CELL_TITLES).coerceAtLeast(0),
            count = titles.size,
            holiday = holiday?.title,
            publicHoliday = holiday?.holiday == HolidayKind.PUBLIC,
        )
    }

    /** 칸을 누르면 갈 곳: 그 날 묶음, 없으면 그 날 일정이 보이는 묶음. 일정이 이 달 목록에 없으면 오늘 묶음 */
    private fun href(day: LocalDate): String? {
        if (!inMonth(day)) return null
        val agendaDays = spansOn(day).mapNotNull { it.agendaDayIn(month, today) }
        if (day in agendaDays) return "#${anchor(day)}"
        if (agendaDays.isNotEmpty()) return "#${anchor(agendaDays.first())}"
        if (day in agendaByDay) return "#${anchor(day)}"
        return todayHref().takeIf { spansOn(day).isNotEmpty() }
    }

    private fun todayHref(): String {
        if (inMonth(today)) return "#${anchor(today)}"
        return "/calendar?month=${YearMonth.from(today)}#${anchor(today)}"
    }

    private fun agendaDay(day: LocalDate) = AgendaDay(
        label = day.toKoreanText(),
        anchor = anchor(day),
        today = day == today,
        rows = agendaByDay.getValue(day).map { it.toRow(day) },
        holidays = holidaysOn(day).joinToString(" · ") { holidayText(it) }.ifEmpty { null },
        publicHoliday = hasPublicHoliday(day),
    )

    private fun holidayText(event: CalendarEventView) = if (event.holiday == HolidayKind.PUBLIC) event.title else "${event.title}(기념일)"

    private fun hasPublicHoliday(day: LocalDate) = holidaysOn(day).any { it.holiday == HolidayKind.PUBLIC }

    private fun spansOn(day: LocalDate) = spansByDay.getValue(day)

    private fun holidaysOn(day: LocalDate) = holidaysByDay.getValue(day)

    private fun inMonth(day: LocalDate) = YearMonth.from(day) == month

    private fun anchor(day: LocalDate) = "d-$day"

    companion object {
        private const val CELL_TITLES = 2
    }
}
