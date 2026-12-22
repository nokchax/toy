package com.nokchax.toy.web.web

import com.nokchax.toy.common.calendar.CalendarEventView
import java.time.LocalDate
import java.time.YearMonth

data class CalendarMonth(
    val weekdays: List<String>,
    val weeks: List<List<DayCell>>,
    val upcoming: List<AgendaDay>,
    val pastNewestFirst: List<AgendaDay>,
    val count: Int,
) {
    companion object {
        fun of(month: YearMonth, events: List<CalendarEventView>, today: LocalDate): CalendarMonth = CalendarMonthLayout(month, events, today).toCalendarMonth()
    }
}

data class DayCell(
    val day: Int,
    val anchor: String,
    val href: String?,
    val inMonth: Boolean,
    val today: Boolean,
    val weekday: String,
    val titles: List<String>,
    val more: Int,
    val count: Int,
    val holiday: String? = null,
    val publicHoliday: Boolean = false,
)

data class AgendaDay(
    val label: String,
    val anchor: String,
    val today: Boolean,
    val rows: List<AgendaRow>,
    val holidays: String? = null,
    val publicHoliday: Boolean = false,
)

data class AgendaRow(
    val time: String,
    val title: String,
    val initial: String,
    val sub: String,
    val memo: String?,
    val allDay: Boolean,
)
