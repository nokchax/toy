package com.nokchax.toy.common.calendar

import java.time.LocalDate
import java.time.LocalDateTime

data class CalendarEventView(
    val id: String,
    val title: String,
    val start: String,
    val end: String,
    val allDay: Boolean,
    val location: String?,
    val memo: String?,
    val holiday: HolidayKind? = null,
) {
    fun startAt(): LocalDateTime = at(start)

    fun endAt(): LocalDateTime = at(end)

    private fun at(text: String): LocalDateTime = if (allDay) LocalDate.parse(text).atStartOfDay() else LocalDateTime.parse(text, SHOWN_TIME)

    companion object {
        fun of(event: GoogleEvent): CalendarEventView {
            val period = EventPeriod.of(event)
            return CalendarEventView(
                id = event.id ?: "",
                title = event.summary ?: "(제목 없음)",
                start = period.start.shown(),
                end = period.end.shown(),
                allDay = period.start is EventTime.Day,
                location = event.location,
                memo = event.description,
            )
        }
    }
}

enum class HolidayKind { PUBLIC, OBSERVANCE }
