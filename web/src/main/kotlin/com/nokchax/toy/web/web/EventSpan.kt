package com.nokchax.toy.web.web

import com.nokchax.toy.common.calendar.CalendarEventView
import com.nokchax.toy.common.function.initial
import com.nokchax.toy.common.function.toMonthDayText
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/** 일정 하나가 걸친 날들 */
data class EventSpan(val event: CalendarEventView, val start: LocalDateTime, val end: LocalDateTime) {
    val allDay: Boolean = event.allDay
    val firstDay: LocalDate = start.toLocalDate()
    val lastDay: LocalDate = maxOf(firstDay, if (endsAtMidnight()) end.toLocalDate().minusDays(1) else end.toLocalDate())

    private val multiDay = firstDay != lastDay

    fun covers(day: LocalDate): Boolean = day in firstDay..lastDay

    fun touches(month: YearMonth): Boolean = firstDay <= month.atEndOfMonth() && lastDay >= month.atDay(1)

    /** 목록에서 이 일정을 보일 날: 끝난 일정은 시작한 날, 아니면 오늘 이후 첫날. 그 날이 이 달이 아니면 null */
    fun agendaDayIn(month: YearMonth, today: LocalDate): LocalDate? {
        if (!touches(month)) return null
        val ended = lastDay < today
        val shownFrom = if (ended) firstDay else today
        return maxOf(firstDay, month.atDay(1), shownFrom).takeIf { YearMonth.from(it) == month }
    }

    fun toRow(day: LocalDate) = AgendaRow(
        time = timeText(day),
        title = event.title,
        initial = event.title.initial(),
        sub = listOfNotNull(periodText(), event.location?.takeIf { it.isNotBlank() }).joinToString(" · "),
        memo = event.memo?.takeIf { it.isNotBlank() }?.lines()?.first(),
        allDay = allDay,
    )

    private fun endsAtMidnight() = !allDay && end.toLocalTime() == LocalTime.MIDNIGHT && end.isAfter(start)

    private fun timeText(day: LocalDate): String = when {
        allDay -> ALL_DAY
        !multiDay -> "${start.format(TIME)}–${end.format(TIME)}"
        day == firstDay -> "${start.format(TIME)}부터"
        day == lastDay -> "${end.format(TIME)}까지"
        else -> ALL_DAY
    }

    private fun periodText(): String? {
        if (!multiDay) return null
        return "${firstDay.toMonthDayText()}–${lastDay.toMonthDayText()}"
    }

    companion object {
        fun of(event: CalendarEventView) = EventSpan(event, event.startAt(), event.endAt())

        private const val ALL_DAY = "하루 종일"
        private val TIME = DateTimeFormatter.ofPattern("HH:mm")
    }
}
