package com.nokchax.toy.common.calendar

import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.toIsoDate
import com.nokchax.toy.common.function.today
import com.nokchax.toy.common.function.trimToNull
import org.springframework.web.client.HttpClientErrorException
import java.time.Clock
import java.time.LocalDate
import java.time.temporal.ChronoUnit

class CalendarService(
    private val api: GoogleCalendarApi,
    private val properties: CalendarProperties,
    private val clock: Clock,
) {
    private val calendarId get() = properties.calendarId.ifBlank { botError("구글 캘린더 설정이 없다옹") }
    private val holidayCalendar = HolidayCalendar(api, properties, clock)

    fun list(from: String?, to: String?, query: String?, holidays: Boolean = true): List<CalendarEventView> {
        checkEnabled()
        val start = from?.toIsoDate() ?: today()
        val end = to?.toIsoDate() ?: start.plusDays(DEFAULT_DAYS - 1)
        validateRange(start, end)

        val word = query.trimToNull()
        val events = call(null) { api.events(calendarId, start, end.plusDays(1), word) }.map { CalendarEventView.of(it) }
        if (!holidays) return events
        val found = holidayCalendar.between(start, end).filter { word == null || it.title.contains(word, ignoreCase = true) }
        return (found + events).sortedWith(HOLIDAY_FIRST)
    }

    fun add(title: String, start: String, end: String?, location: String?, memo: String?): CalendarEventView {
        checkEnabled()
        if (title.isBlank()) botError("일정 제목이 비었다옹")
        val period = EventTime.parse(start).until(end?.let { EventTime.parse(it) })
        val event = GoogleEvent(
            summary = title.trim(),
            description = memo?.ifBlank { null },
            location = location?.ifBlank { null },
            start = period.googleStart(),
            end = period.googleEnd(),
        )
        return CalendarEventView.of(call(null) { api.insert(calendarId, event) })
    }

    /** 넘긴 것만 바꾼다. 메모 · 장소는 빈 글을 주면 지운다 */
    fun update(eventId: String, title: String?, start: String?, end: String?, location: String?, memo: String?): CalendarEventView {
        checkEnabled()
        val fields = linkedMapOf<String, Any?>()
        title?.let { fields["summary"] = it.trim().ifBlank { botError("일정 제목이 비었다옹") } }
        location?.let { fields["location"] = it }
        memo?.let { fields["description"] = it }
        if (start != null || end != null) {
            val period = changedPeriod(EventPeriod.of(fetch(eventId)), start, end)
            fields["start"] = period.googleStart().asPatch()
            fields["end"] = period.googleEnd().asPatch()
        }
        if (fields.isEmpty()) botError("바꿀 것이 없다옹")
        return CalendarEventView.of(call(eventId) { api.patch(calendarId, eventId, fields) })
    }

    fun delete(eventId: String): CalendarEventView {
        checkEnabled()
        val existing = fetch(eventId)
        if (existing.cancelled) botError("이미 지운 일정이다옹 ($eventId)")
        call(eventId) { api.delete(calendarId, eventId) }
        return CalendarEventView.of(existing)
    }

    fun get(eventId: String): CalendarEventView {
        checkEnabled()
        val event = fetch(eventId)
        if (event.cancelled) botError("없는 일정이다옹 ($eventId)")
        return CalendarEventView.of(event)
    }

    /** 봇이 보여 준 짧은 id 로 일정을 찾는다. 긴 id 는 그대로 돌려준다 */
    fun resolve(ref: String): String {
        val text = ref.trim()
        if (text.length > SHORT_ID) return text
        val today = today()
        val nearby = list(today.minusDays(RESOLVE_PAST_DAYS).toString(), today.plusDays(RESOLVE_FUTURE_DAYS).toString(), null, holidays = false)
        val found = nearby.filter { it.id.startsWith(text) }.distinctBy { it.id }
        return when (found.size) {
            1 -> found.single().id
            0 -> botError("[$text] 로 시작하는 일정이 없다옹 (지난 ${RESOLVE_PAST_DAYS}일 ~ 앞으로 ${RESOLVE_FUTURE_DAYS}일)")
            else -> botError("[$text] 로 시작하는 일정이 여럿이다옹: ${found.joinToString { it.title }}")
        }
    }

    private fun checkEnabled() {
        if (!properties.enabled) botError("구글 캘린더 설정이 없다옹 (TOY_GOOGLE_CALENDAR_ID · TOY_GOOGLE_SERVICE_ACCOUNT_KEY)")
    }

    private fun validateRange(start: LocalDate, end: LocalDate) {
        if (end.isBefore(start)) botError("끝 날짜($end)가 시작 날짜($start)보다 앞이다옹")
        if (ChronoUnit.DAYS.between(start, end) >= MAX_DAYS) botError("한 번에 ${MAX_DAYS}일까지만 볼 수 있다옹")
    }

    private fun today(): LocalDate = clock.withZone(CALENDAR_ZONE).today()

    /** 시작만 바꾸면 길이를 지킨다 */
    private fun changedPeriod(old: EventPeriod, start: String?, end: String?): EventPeriod {
        val newStart = start?.let { EventTime.parse(it) } ?: old.start
        val newEnd = end?.let { EventTime.parse(it) }
        if (start == null) return newStart.until(newEnd ?: old.end)
        return newStart.until(newEnd, old)
    }

    private fun fetch(eventId: String): GoogleEvent = call(eventId) { api.get(calendarId, eventId) }

    private fun <T> call(eventId: String?, block: () -> T): T = try {
        block()
    } catch (e: HttpClientErrorException) {
        when (e.statusCode.value()) {
            404, 410 -> botError("없는 일정이다옹 (${eventId ?: "캘린더"})")
            401, 403 -> botError("구글 캘린더에 접근할 수 없다옹. 서비스 계정에 캘린더를 \"일정 변경\" 권한으로 공유했는지 확인해줘라옹")
            400 -> botError("구글 캘린더가 거절했다옹: ${e.responseBodyAsString.take(MAX_ERROR_LENGTH)}")
            else -> throw e
        }
    }

    /** PATCH 는 안의 필드끼리 합쳐지므로 안 쓰는 쪽(date / dateTime)을 null 로 지운다 */
    private fun GoogleEventTime.asPatch(): Map<String, Any?> = mapOf("date" to date, "dateTime" to dateTime, "timeZone" to timeZone)

    companion object {
        const val SHORT_ID = 6

        private const val DEFAULT_DAYS = 7L
        private const val MAX_DAYS = 92L
        private const val RESOLVE_PAST_DAYS = 30L
        private const val RESOLVE_FUTURE_DAYS = 61L
        private const val MAX_ERROR_LENGTH = 300
        private const val DATE_LENGTH = 10

        /** 날짜 순. 같은 날은 공휴일이 먼저다 */
        private val HOLIDAY_FIRST = compareBy<CalendarEventView>({ it.start.take(DATE_LENGTH) }, { it.holiday == null }, { it.start })
    }
}
