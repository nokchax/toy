package com.nokchax.toy.external.web

import com.nokchax.toy.common.calendar.CalendarEventView
import com.nokchax.toy.common.calendar.HolidayKind
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

data class CalendarMonth(
    val weekdays: List<String>,
    val weeks: List<List<DayCell>>,
    val upcoming: List<AgendaDay>,
    val pastNewestFirst: List<AgendaDay>,
    val count: Int,
) {
    companion object {
        private val TIME = DateTimeFormatter.ofPattern("HH:mm")

        private const val CELL_TITLES = 2

        fun gridRange(month: YearMonth): Pair<LocalDate, LocalDate> = month.atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY)) to
            month.atEndOfMonth().with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))

        val WEEKDAYS = listOf("일", "월", "화", "수", "목", "금", "토")

        fun gridDays(month: YearMonth): List<LocalDate> = gridRange(month).let { (first, last) -> generateSequence(first) { it.plusDays(1) }.takeWhile { !it.isAfter(last) }.toList() }

        fun weekday(day: LocalDate, publicHoliday: Boolean = false): String = when {
            day.dayOfWeek == DayOfWeek.SUNDAY || publicHoliday -> "sun"
            day.dayOfWeek == DayOfWeek.SATURDAY -> "sat"
            else -> ""
        }

        fun of(month: YearMonth, events: List<CalendarEventView>, today: LocalDate): CalendarMonth {
            val (holidays, mine) = events.partition { it.holiday != null }
            val spans = mine.map { Span.of(it) }.sortedWith(compareBy({ !it.allDay }, { it.start }))
            val holidaySpans = holidays.map { Span.of(it) }.sortedBy { it.event.holiday }
            val days = gridDays(month)
            val byDay = days.associateWith { day -> spans.filter { it.covers(day) } }
            val holidaysByDay = days.associateWith { day -> holidaySpans.filter { it.covers(day) }.map { it.event } }

            fun agendaDay(span: Span): LocalDate? = span.takeIf { it.touches(month) }
                ?.let { maxOf(it.firstDay, month.atDay(1), if (it.endedBefore(today)) it.firstDay else today) }
                ?.takeIf { YearMonth.from(it) == month }

            val spansByAgendaDay = spans.groupBy(::agendaDay)
            val agendaByDay = days
                .filter { YearMonth.from(it) == month }
                .associateWith { spansByAgendaDay[it].orEmpty() }
                .filter { (day, list) -> list.isNotEmpty() || holidaysByDay.getValue(day).isNotEmpty() }
            val todayHref = if (YearMonth.from(today) == month) "#${anchor(today)}" else "/calendar?month=${YearMonth.from(today)}#${anchor(today)}"

            fun href(day: LocalDate): String? {
                if (YearMonth.from(day) != month) return null
                val dayAgendaDays = byDay.getValue(day).mapNotNull(::agendaDay)
                val target = day.takeIf { it in dayAgendaDays } ?: dayAgendaDays.firstOrNull() ?: day.takeIf { it in agendaByDay }
                return target?.let { "#${anchor(it)}" } ?: todayHref.takeIf { byDay.getValue(day).isNotEmpty() }
            }

            val cells = byDay.map { (day, list) ->
                val dayHolidays = holidaysByDay.getValue(day)
                DayCell(
                    day = day.dayOfMonth,
                    anchor = anchor(day),
                    href = href(day),
                    inMonth = YearMonth.from(day) == month,
                    today = day == today,
                    weekday = weekday(day, dayHolidays.any { it.holiday == HolidayKind.PUBLIC }),
                    titles = list.take(CELL_TITLES).map { it.event.title },
                    more = (list.size - CELL_TITLES).coerceAtLeast(0),
                    count = list.size,
                    holiday = dayHolidays.firstOrNull()?.title,
                    publicHoliday = dayHolidays.firstOrNull()?.holiday == HolidayKind.PUBLIC,
                )
            }

            fun agendaDay(day: LocalDate, list: List<Span>): AgendaDay {
                val dayHolidays = holidaysByDay.getValue(day)
                return AgendaDay(
                    label = "${day.monthValue}월 ${day.dayOfMonth}일 ${day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.KOREAN)}",
                    anchor = anchor(day),
                    today = day == today,
                    rows = list.map { it.row(day) },
                    holidays = dayHolidays.joinToString(" · ") { if (it.holiday == HolidayKind.PUBLIC) it.title else "${it.title}(기념일)" }.ifEmpty { null },
                    publicHoliday = dayHolidays.any { it.holiday == HolidayKind.PUBLIC },
                )
            }

            val (past, upcoming) = agendaByDay.toList().partition { (day, _) -> day.isBefore(today) }
            return CalendarMonth(
                weekdays = WEEKDAYS,
                weeks = cells.chunked(7),
                upcoming = upcoming.map { (day, list) -> agendaDay(day, list) },
                pastNewestFirst = past.reversed().map { (day, list) -> agendaDay(day, list) },
                count = spans.count { it.touches(month) },
            )
        }

        private fun anchor(day: LocalDate) = "d-$day"

        private data class Span(val event: CalendarEventView, val allDay: Boolean, val start: LocalDateTime, val end: LocalDateTime) {
            val firstDay: LocalDate get() = start.toLocalDate()
            val lastDay: LocalDate
                get() = when {
                    allDay -> end.toLocalDate()
                    end.toLocalTime() == LocalTime.MIDNIGHT && end.isAfter(start) -> end.toLocalDate().minusDays(1)
                    else -> end.toLocalDate()
                }.let { if (it.isBefore(firstDay)) firstDay else it }

            fun covers(day: LocalDate) = !day.isBefore(firstDay) && !day.isAfter(lastDay)

            fun touches(month: YearMonth) = !month.atEndOfMonth().isBefore(firstDay) && !month.atDay(1).isAfter(lastDay)

            fun endedBefore(day: LocalDate) = lastDay.isBefore(day)

            fun row(day: LocalDate): AgendaRow {
                val multiDay = firstDay != lastDay
                val time = when {
                    allDay -> "하루 종일"
                    !multiDay -> "${start.format(TIME)}–${end.format(TIME)}"
                    day == firstDay -> "${start.format(TIME)}부터"
                    day == lastDay -> "${end.format(TIME)}까지"
                    else -> "하루 종일"
                }
                val period = if (multiDay) "${firstDay.monthValue}/${firstDay.dayOfMonth}–${lastDay.monthValue}/${lastDay.dayOfMonth}" else null
                return AgendaRow(
                    time = time,
                    title = event.title,
                    initial = event.title.trim().take(1).ifEmpty { "?" },
                    sub = listOfNotNull(period, event.location?.takeIf { it.isNotBlank() }).joinToString(" · "),
                    memo = event.memo?.takeIf { it.isNotBlank() }?.lines()?.first(),
                    allDay = allDay,
                )
            }

            companion object {
                fun of(e: CalendarEventView) = Span(e, e.allDay, e.startAt(), e.endAt())
            }
        }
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
