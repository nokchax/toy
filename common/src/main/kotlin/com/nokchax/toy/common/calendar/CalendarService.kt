package com.nokchax.toy.common.calendar

import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.toIsoDate
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.web.client.HttpClientErrorException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap

private val log = KotlinLogging.logger {}

class CalendarService(
    private val api: GoogleCalendarApi,
    private val properties: CalendarProperties,
    private val clock: Clock,
) {
    private val calendarId get() = properties.calendarId.ifBlank { botError("구글 캘린더 설정이 없다옹") }
    private val holidayYears = ConcurrentHashMap<Int, Holidays>()

    fun list(from: String?, to: String?, query: String?, holidays: Boolean = true): List<CalendarEventView> {
        check()
        val start = from?.toIsoDate() ?: LocalDate.now(clock.withZone(ZONE))
        val end = to?.toIsoDate() ?: start.plusDays(DEFAULT_DAYS - 1)
        if (end.isBefore(start)) botError("끝 날짜($end)가 시작 날짜($start)보다 앞이다옹")
        if (ChronoUnit.DAYS.between(start, end) >= MAX_DAYS) botError("한 번에 ${MAX_DAYS}일까지만 볼 수 있다옹")

        val q = query?.trim()?.ifBlank { null }
        val events = call(null) { events(calendarId, start, end.plusDays(1), q) }.map { view(it) }
        if (!holidays) return events
        val found = holidays(start, end).filter { q == null || it.title.contains(q, ignoreCase = true) }
        return (found + events).sortedWith(compareBy({ it.start.take(10) }, { it.holiday == null }, { it.start }))
    }

    fun holidays(start: LocalDate, end: LocalDate): List<CalendarEventView> = (start.year..end.year)
        .flatMap { holidaysOf(it) }
        .filter { !LocalDate.parse(it.start).isAfter(end) && !LocalDate.parse(it.end).isBefore(start) }

    private fun holidaysOf(year: Int): List<CalendarEventView> {
        if (properties.holidayCalendarId.isBlank()) return emptyList()
        val cached = holidayYears[year]
        val now = clock.instant()
        if (cached != null && now.isBefore(cached.until)) return cached.events
        return try {
            loadHolidays(year).also { holidayYears[year] = Holidays(now.plus(HOLIDAY_TTL), it) }
        } catch (e: RuntimeException) {
            log.warn(e) { "holidays $year: failed to load" }
            (cached?.events ?: emptyList()).also { holidayYears[year] = Holidays(now.plus(HOLIDAY_RETRY), it) }
        }
    }

    private fun loadHolidays(year: Int): List<CalendarEventView> {
        fun load(id: String) = events(id, LocalDate.of(year, 1, 1), LocalDate.of(year + 1, 1, 1), null).filter { it.start?.date != null }
        val official = properties.officialHolidayCalendarId.takeIf { it.isNotBlank() }?.let { id ->
            runCatching { load(id) }.onFailure { log.warn(it) { "official holidays $year: failed to load" } }.getOrNull()
        }.orEmpty().map { view(it).copy(holiday = HolidayKind.PUBLIC) }
        val officialKeys = official.map { it.start to it.title }.toSet()
        val all = load(properties.holidayCalendarId).map { e ->
            val v = view(e)
            val public = (v.start to v.title) in officialKeys || e.description?.trim()?.let { it.startsWith("공휴일") || it.startsWith("Public holiday") } == true
            v.copy(holiday = if (public) HolidayKind.PUBLIC else HolidayKind.OBSERVANCE, memo = null)
        }
        val allKeys = all.map { it.start to it.title }.toSet()
        return (all + official.filter { (it.start to it.title) !in allKeys }.map { it.copy(memo = null) }).sortedBy { it.start }
    }

    private class Holidays(val until: Instant, val events: List<CalendarEventView>)

    private fun events(id: String, from: LocalDate, until: LocalDate, q: String?): List<GoogleEvent> = api.list(id, utc(from.atStartOfDay()), utc(until.atStartOfDay()), q, singleEvents = true, orderBy = "startTime", maxResults = MAX_RESULTS, timeZone = ZONE.id).items.filter { !it.cancelled }

    private fun fetch(eventId: String): GoogleEvent = call(eventId) { api.get(calendarId, eventId) }

    fun add(title: String, start: String, end: String?, location: String?, memo: String?): CalendarEventView {
        check()
        if (title.isBlank()) botError("일정 제목이 비었다옹")
        val (startTime, endTime) = range(parse(start), end?.let { parse(it) }, null)
        val event = GoogleEvent(summary = title.trim(), description = memo?.ifBlank { null }, location = location?.ifBlank { null }, start = startTime, end = endTime)
        return view(call(null) { api.insert(calendarId, event) })
    }

    fun update(eventId: String, title: String?, start: String?, end: String?, location: String?, memo: String?): CalendarEventView {
        check()
        val fields = linkedMapOf<String, Any?>()
        title?.let { fields["summary"] = it.trim().ifBlank { botError("일정 제목이 비었다옹") } }
        location?.let { fields["location"] = it }
        memo?.let { fields["description"] = it }
        if (start != null || end != null) {
            val existing = fetch(eventId)
            val old = When.of(existing.start) to When.of(existing.end, end = true)
            val newStart = start?.let { parse(it) } ?: old.first
            val newEnd = end?.let { parse(it) } ?: if (start != null) null else old.second
            val (startTime, endTime) = range(newStart, newEnd, old.takeIf { start != null && end == null })
            fields["start"] = startTime.asPatch()
            fields["end"] = endTime.asPatch()
        }
        if (fields.isEmpty()) botError("바꿀 것이 없다옹")
        return view(call(eventId) { api.patch(calendarId, eventId, fields) })
    }

    fun delete(eventId: String): CalendarEventView {
        check()
        val existing = fetch(eventId)
        if (existing.cancelled) botError("이미 지운 일정이다옹 ($eventId)")
        call(eventId) { api.delete(calendarId, eventId) }
        return view(existing)
    }

    fun get(eventId: String): CalendarEventView {
        check()
        val event = fetch(eventId)
        if (event.cancelled) botError("없는 일정이다옹 ($eventId)")
        return view(event)
    }

    fun resolve(ref: String): String {
        val text = ref.trim()
        if (text.length > SHORT_ID) return text
        val today = LocalDate.now(clock.withZone(ZONE))
        val found = list(today.minusDays(RESOLVE_PAST_DAYS).toString(), today.plusDays(RESOLVE_FUTURE_DAYS).toString(), null, holidays = false).filter { it.id.startsWith(text) }.distinctBy { it.id }
        return when (found.size) {
            1 -> found.single().id
            0 -> botError("[$text] 로 시작하는 일정이 없다옹 (지난 ${RESOLVE_PAST_DAYS}일 ~ 앞으로 ${RESOLVE_FUTURE_DAYS}일)")
            else -> botError("[$text] 로 시작하는 일정이 여럿이다옹: ${found.joinToString { it.title }}")
        }
    }

    private fun check() {
        if (!properties.enabled) botError("구글 캘린더 설정이 없다옹 (TOY_GOOGLE_CALENDAR_ID · TOY_GOOGLE_SERVICE_ACCOUNT_KEY)")
    }

    private fun <T> call(eventId: String?, block: () -> T): T = try {
        block()
    } catch (e: HttpClientErrorException) {
        when (e.statusCode.value()) {
            404, 410 -> botError("없는 일정이다옹 (${eventId ?: "캘린더"})")
            401, 403 -> botError("구글 캘린더에 접근할 수 없다옹. 서비스 계정에 캘린더를 \"일정 변경\" 권한으로 공유했는지 확인해줘라옹")
            400 -> botError("구글 캘린더가 거절했다옹: ${e.responseBodyAsString.take(300)}")
            else -> throw e
        }
    }

    private fun range(start: When, end: When?, old: Pair<When, When>?): Pair<GoogleEventTime, GoogleEventTime> = when (start) {
        is When.Day -> {
            val last = when (end) {
                is When.Day -> end.date
                is When.At -> botError("시작이 하루 종일이면 끝도 날짜(yyyy-MM-dd)로 줘라옹")
                null -> start.date.plusDays(old?.daysLong() ?: 0)
            }
            if (last.isBefore(start.date)) botError("끝 날짜($last)가 시작 날짜(${start.date})보다 앞이다옹")
            GoogleEventTime(date = start.date.toString()) to GoogleEventTime(date = last.plusDays(1).toString())
        }

        is When.At -> {
            val endTime = when (end) {
                is When.At -> end.time
                is When.Day -> botError("시작이 시각이면 끝도 시각(yyyy-MM-ddTHH:mm)으로 줘라옹")
                null -> start.time.plus(old?.duration() ?: DEFAULT_LENGTH)
            }
            if (!endTime.isAfter(start.time)) botError("끝 시각(${endTime.format(SHOWN)})이 시작 시각(${start.time.format(SHOWN)})보다 뒤여야 한다옹")
            at(start.time) to at(endTime)
        }
    }

    private fun Pair<When, When>.daysLong(): Long? = (first as? When.Day)?.let { s -> (second as? When.Day)?.let { ChronoUnit.DAYS.between(s.date, it.date) } }

    private fun Pair<When, When>.duration(): Duration? = (first as? When.At)?.let { s -> (second as? When.At)?.let { Duration.between(s.time, it.time) } }

    private fun at(time: LocalDateTime) = GoogleEventTime(dateTime = rfc3339(time), timeZone = ZONE.id)

    /** PATCH 는 안의 필드끼리 합쳐지므로 안 쓰는 쪽(date / dateTime)을 null 로 지운다 */
    private fun GoogleEventTime.asPatch(): Map<String, Any?> = mapOf("date" to date, "dateTime" to dateTime, "timeZone" to timeZone)

    private fun view(event: GoogleEvent): CalendarEventView {
        val start = When.of(event.start)
        val end = When.of(event.end, end = true)
        return CalendarEventView(
            id = event.id ?: "",
            title = event.summary ?: "(제목 없음)",
            start = start.shown(),
            end = end.shown(),
            allDay = start is When.Day,
            location = event.location,
            memo = event.description,
        )
    }

    private sealed interface When {
        fun shown(): String

        data class Day(val date: LocalDate) : When {
            override fun shown() = date.toString()
        }

        data class At(val time: LocalDateTime) : When {
            override fun shown(): String = time.format(SHOWN)
        }

        companion object {
            fun of(time: GoogleEventTime?, end: Boolean = false): When = when {
                time?.dateTime != null -> At(OffsetDateTime.parse(time.dateTime).atZoneSameInstant(ZONE).toLocalDateTime())
                time?.date != null -> Day(LocalDate.parse(time.date).let { if (end) it.minusDays(1) else it })
                else -> botError("일정 시각을 읽지 못했다옹")
            }
        }
    }

    companion object {
        private val ZONE: ZoneId = ZoneId.of("Asia/Seoul")
        internal val SHOWN: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        private val RFC3339: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")
        private val DEFAULT_LENGTH: Duration = Duration.ofHours(1)
        private const val DEFAULT_DAYS = 7L
        private const val MAX_DAYS = 92L
        private const val RESOLVE_PAST_DAYS = 30L
        private const val RESOLVE_FUTURE_DAYS = 61L
        private const val MAX_RESULTS = 250
        private val HOLIDAY_TTL: Duration = Duration.ofDays(1)
        private val HOLIDAY_RETRY: Duration = Duration.ofMinutes(10)

        const val SHORT_ID = 6

        /** 구글은 초까지 있어야 받는다 (OffsetDateTime.toString 은 0초를 뺀다) */
        private fun rfc3339(time: LocalDateTime): String = time.atZone(ZONE).format(RFC3339)

        /** 주소(쿼리)에 넣는 시각은 UTC "Z" 로: "+09:00" 의 + 가 인코딩되지 않아 공백으로 읽힌다 */
        private fun utc(time: LocalDateTime): String = time.atZone(ZONE).toInstant().toString()

        private fun parse(text: String): When {
            val trimmed = text.trim()
            return try {
                if (trimmed.length == 10) When.Day(LocalDate.parse(trimmed)) else When.At(LocalDateTime.parse(trimmed.replace(' ', 'T')))
            } catch (_: DateTimeParseException) {
                botError("시각은 yyyy-MM-ddTHH:mm (하루 종일은 yyyy-MM-dd) 로 줘라옹: $text")
            }
        }
    }
}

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

    private fun at(text: String): LocalDateTime = if (allDay) LocalDate.parse(text).atStartOfDay() else LocalDateTime.parse(text, CalendarService.SHOWN)
}

enum class HolidayKind { PUBLIC, OBSERVANCE }
