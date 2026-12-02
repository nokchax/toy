package com.nokchax.toy.bot.calendar

import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.bot.command.buttons
import com.nokchax.toy.common.calendar.CalendarEventView
import com.nokchax.toy.common.calendar.CalendarService
import com.nokchax.toy.common.calendar.HolidayKind
import com.nokchax.toy.common.function.ellipsis
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** /cal 응답 글과 버튼. 일정마다 id 앞 몇 글자를 [6p6l5s] 처럼 붙여 /cal mv · del 에 쓴다 */
object CalendarFormats {
    private val DAY = DateTimeFormatter.ofPattern("M/d(E)", Locale.KOREAN)
    private val TIME = DateTimeFormatter.ofPattern("HH:mm")
    private val SHOWN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    private const val MAX_DELETE_BUTTONS = 8
    private const val BUTTON_TITLE_LENGTH = 12

    fun list(from: LocalDate, to: LocalDate, events: List<CalendarEventView>, query: String? = null): String {
        val header = "📅 ${from.format(DAY)}${if (to != from) " ~ ${to.format(DAY)}" else ""}${query?.let { " \"$it\"" } ?: ""}"
        if (events.isEmpty()) return "$header\n일정이 없다옹"
        val days = events.groupBy { startDate(it) }.entries.joinToString("\n\n") { (day, dayEvents) ->
            "${day.format(DAY)}\n" + dayEvents.joinToString("\n") { "- ${line(it)}" }
        }
        return "$header\n\n$days"
    }

    /** 일정: "15:00~16:00 치과 [6p6l5s]", 공휴일: "🎌 기독탄신일", 기념일: "🎗 어버이날 (기념일)" */
    private fun line(event: CalendarEventView): String = when (event.holiday) {
        HolidayKind.PUBLIC -> "🎌 ${event.title}"
        HolidayKind.OBSERVANCE -> "🎗 ${event.title} (기념일)"
        null -> "${timePart(event)} ${event.title} ${shortId(event)}"
    }

    /** 일정마다 🗑 버튼 (앞에서부터 몇 개만, 공휴일은 빼고) */
    fun listButtons(events: List<CalendarEventView>): List<List<Button>> = events
        .filter { it.holiday == null }
        .mapNotNull { e -> "/cal del ${e.id}".takeIf { it.toByteArray().size <= 64 }?.let { Button("🗑 ${startDate(e).format(DAY)} ${e.title.ellipsis(BUTTON_TITLE_LENGTH)}", it) } }
        .take(MAX_DELETE_BUTTONS)
        .chunked(2)

    /** "12/2(수) 15:00~16:00 치과 [6p6l5s]" */
    fun one(event: CalendarEventView): String = buildString {
        append(startDate(event).format(DAY)).append(' ').append(timePart(event)).append(' ').append(event.title).append(' ').append(shortId(event))
        event.location?.takeIf { it.isNotBlank() }?.let { append("\n📍 ").append(it) }
        event.memo?.takeIf { it.isNotBlank() }?.let { append("\n📝 ").append(it) }
    }

    fun eventButtons(event: CalendarEventView): List<List<Button>> = buttons(
        listOfNotNull(
            "/cal del ${event.id}".takeIf { it.toByteArray().size <= 64 }?.let { Button("🗑 지우기", it) },
            Button("📅 그날 일정", "/cal ${startDate(event)}"),
        ),
    )

    fun deleted(event: CalendarEventView): String = "🗑 지웠다옹\n${one(event)}\n(잘못 지웠으면 구글 캘린더 휴지통에서 되살려줘라옹)"

    private fun shortId(event: CalendarEventView) = "[${event.id.take(CalendarService.SHORT_ID)}]"

    private fun startDate(event: CalendarEventView): LocalDate = LocalDate.parse(event.start.take(10))

    /** "15:00~16:00", "하루 종일", 여러 날이면 "~12/26(토)", 다음 날 끝나면 "23:00~12/3(목) 01:00" */
    private fun timePart(event: CalendarEventView): String {
        if (event.allDay) return if (event.end != event.start) "~${LocalDate.parse(event.end).format(DAY)}" else "하루 종일"
        val start = LocalDateTime.parse(event.start, SHOWN)
        val end = LocalDateTime.parse(event.end, SHOWN)
        val endText = if (end.toLocalDate() == start.toLocalDate()) end.format(TIME) else "${end.format(DAY)} ${end.format(TIME)}"
        return "${start.format(TIME)}~$endText"
    }
}
