package com.nokchax.toy.common.calendar

import io.github.oshai.kotlinlogging.KotlinLogging
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/** 구글의 공휴일 캘린더. 해마다 한 번 불러와 하루 동안 기억한다 */
internal class HolidayCalendar(
    private val api: GoogleCalendarApi,
    private val properties: CalendarProperties,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}
    private val years = ConcurrentHashMap<Int, Holidays>()

    fun between(start: LocalDate, end: LocalDate): List<CalendarEventView> = (start.year..end.year)
        .flatMap { ofYear(it) }
        .filter { !LocalDate.parse(it.start).isAfter(end) && !LocalDate.parse(it.end).isBefore(start) }

    /** 불러오지 못하면 전에 불러온 것을 쓰고, 잠시 뒤에 다시 부른다 */
    private fun ofYear(year: Int): List<CalendarEventView> {
        if (properties.holidayCalendarId.isBlank()) return emptyList()
        val cached = years[year]
        val now = clock.instant()
        if (cached != null && now.isBefore(cached.until)) return cached.events
        val loaded = try {
            Holidays(now.plus(KEEP), load(year))
        } catch (e: RuntimeException) {
            log.warn(e) { "holidays $year: failed to load" }
            Holidays(now.plus(RETRY), cached?.events.orEmpty())
        }
        years[year] = loaded
        return loaded.events
    }

    /** 법정 공휴일 캘린더에 있거나 설명에 공휴일이라고 적힌 날만 쉬는 날이고, 나머지는 기념일이다 */
    private fun load(year: Int): List<CalendarEventView> {
        val official = official(year)
        val officialKeys = official.map { it.key() }.toSet()
        val all = events(properties.holidayCalendarId, year).map { event ->
            val view = CalendarEventView.of(event)
            val public = view.key() in officialKeys || saysPublic(event)
            view.copy(holiday = if (public) HolidayKind.PUBLIC else HolidayKind.OBSERVANCE, memo = null)
        }
        val allKeys = all.map { it.key() }.toSet()
        return (all + official.filter { it.key() !in allKeys }).sortedBy { it.start }
    }

    private fun official(year: Int): List<CalendarEventView> {
        val calendarId = properties.officialHolidayCalendarId.ifBlank { return emptyList() }
        return runCatching { events(calendarId, year) }
            .onFailure { log.warn(it) { "official holidays $year: failed to load" } }
            .getOrDefault(emptyList())
            .map { CalendarEventView.of(it).copy(holiday = HolidayKind.PUBLIC, memo = null) }
    }

    private fun events(calendarId: String, year: Int): List<GoogleEvent> = api.events(calendarId, LocalDate.of(year, 1, 1), LocalDate.of(year + 1, 1, 1), null).filter { it.start?.date != null }

    private fun saysPublic(event: GoogleEvent): Boolean {
        val description = event.description?.trim() ?: return false
        return PUBLIC_MARKS.any { description.startsWith(it) }
    }

    private fun CalendarEventView.key(): Pair<String, String> = start to title

    private class Holidays(val until: Instant, val events: List<CalendarEventView>)

    companion object {
        private val KEEP: Duration = Duration.ofDays(1)
        private val RETRY: Duration = Duration.ofMinutes(10)
        private val PUBLIC_MARKS = listOf("공휴일", "Public holiday")
    }
}
