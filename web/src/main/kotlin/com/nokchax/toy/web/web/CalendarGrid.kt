package com.nokchax.toy.web.web

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

/** 일요일에 시작해 토요일에 끝나는 달력. 첫 주와 마지막 주에는 옆 달의 날도 든다 */
object CalendarGrid {
    const val DAYS_PER_WEEK = 7

    val WEEKDAYS = listOf("일", "월", "화", "수", "목", "금", "토")

    fun range(month: YearMonth): Pair<LocalDate, LocalDate> {
        val first = month.atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))
        val last = month.atEndOfMonth().with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
        return first to last
    }

    fun days(month: YearMonth): List<LocalDate> {
        val (first, last) = range(month)
        return first.datesUntil(last.plusDays(1)).toList()
    }

    fun weekdayClass(day: LocalDate, publicHoliday: Boolean = false): String = when {
        day.dayOfWeek == DayOfWeek.SUNDAY || publicHoliday -> "sun"
        day.dayOfWeek == DayOfWeek.SATURDAY -> "sat"
        else -> ""
    }
}
