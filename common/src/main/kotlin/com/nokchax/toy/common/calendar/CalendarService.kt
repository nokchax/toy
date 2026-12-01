package com.nokchax.toy.common.calendar

import com.nokchax.toy.common.exception.botError
import org.springframework.web.client.HttpClientErrorException
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/**
 * 구글 캘린더 일정 조회 · 등록 · 수정 · 삭제 (설정한 캘린더 하나). 시각은 모두 한국 시간이다.
 * 시각 글: "2026-12-02T15:00" (또는 "2026-12-02 15:00") 은 그 시각, "2026-12-02" 는 하루 종일.
 * 하루 종일 일정의 끝 날짜는 그 날을 포함한다 (구글은 다음 날로 받으므로 여기서 바꾼다).
 * 빈은 CalendarConfig 가 만든다 (RestClient 가 있는 앱에서만).
 */
class CalendarService(
    private val api: GoogleCalendarApi,
    private val properties: CalendarProperties,
    private val clock: Clock,
) {
    private val calendarId get() = properties.calendarId.ifBlank { botError("구글 캘린더 설정이 없다옹") }

    fun list(from: String?, to: String?, query: String?): List<CalendarEventView> {
        check()
        val start = from?.let { date(it) } ?: LocalDate.now(clock.withZone(ZONE))
        val end = to?.let { date(it) } ?: start.plusDays(DEFAULT_DAYS - 1)
        if (end.isBefore(start)) botError("끝 날짜($end)가 시작 날짜($start)보다 앞이다옹")
        if (ChronoUnit.DAYS.between(start, end) >= MAX_DAYS) botError("한 번에 ${MAX_DAYS}일까지만 볼 수 있다옹")

        return call(null) {
            api.list(calendarId, utc(start.atStartOfDay()), utc(end.plusDays(1).atStartOfDay()), query?.ifBlank { null }, true, "startTime", MAX_RESULTS, ZONE.id)
        }.items.filter { it.status != "cancelled" }.map { view(it) }
    }

    fun add(title: String, start: String, end: String?, location: String?, memo: String?): CalendarEventView {
        check()
        if (title.isBlank()) botError("일정 제목이 비었다옹")
        val (startTime, endTime) = range(parse(start), end?.let { parse(it) }, null)
        val event = GoogleEvent(summary = title.trim(), description = memo?.ifBlank { null }, location = location?.ifBlank { null }, start = startTime, end = endTime)
        return view(call(null) { api.insert(calendarId, event) })
    }

    /** 넘긴 것만 바꾼다. 시작만 바꾸면 길이를 유지하고, 끝만 바꾸면 시작은 그대로. memo · location 을 "" 로 넘기면 지운다 */
    fun update(eventId: String, title: String?, start: String?, end: String?, location: String?, memo: String?): CalendarEventView {
        check()
        val fields = linkedMapOf<String, Any?>()
        title?.let { fields["summary"] = it.trim().ifBlank { botError("일정 제목이 비었다옹") } }
        location?.let { fields["location"] = it }
        memo?.let { fields["description"] = it }
        if (start != null || end != null) {
            val existing = call(eventId) { api.get(calendarId, eventId) }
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

    /** 지운 일정을 돌려준다 (무엇을 지웠는지 답할 수 있게) */
    fun delete(eventId: String): CalendarEventView {
        check()
        val existing = call(eventId) { api.get(calendarId, eventId) }
        if (existing.status == "cancelled") botError("이미 지운 일정이다옹 ($eventId)")
        call(eventId) { api.delete(calendarId, eventId) }
        return view(existing)
    }

    fun get(eventId: String): CalendarEventView {
        check()
        val event = call(eventId) { api.get(calendarId, eventId) }
        if (event.status == "cancelled") botError("없는 일정이다옹 ($eventId)")
        return view(event)
    }

    /**
     * 명령어로 적은 일정 id 를 찾는다. 목록에는 id 앞 [SHORT_ID] 글자만 보여 주므로,
     * 짧으면 지난 30일 ~ 앞으로 61일 일정에서 그 글자로 시작하는 것을 찾는다.
     */
    fun resolve(ref: String): String {
        val text = ref.trim()
        if (text.length > SHORT_ID) return text
        val today = LocalDate.now(clock.withZone(ZONE))
        val found = list(today.minusDays(30).toString(), today.plusDays(61).toString(), null).filter { it.id.startsWith(text) }.distinctBy { it.id }
        return when (found.size) {
            1 -> found.single().id
            0 -> botError("[$text] 로 시작하는 일정이 없다옹 (지난 30일 ~ 앞으로 61일)")
            else -> botError("[$text] 로 시작하는 일정이 여럿이다옹: ${found.joinToString { it.title }}")
        }
    }

    private fun check() {
        if (!properties.enabled) botError("구글 캘린더 설정이 없다옹 (TOY_GOOGLE_CALENDAR_ID · TOY_GOOGLE_SERVICE_ACCOUNT_KEY)")
    }

    /** 사람이 고칠 수 있는 실패(없는 일정, 권한, 잘못된 값)는 이유를 돌려준다 */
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

    /**
     * 시작 · 끝을 구글 형식으로. 끝이 없으면: 예전 일정 길이(시작만 바꿀 때) → 기본 길이(1시간 · 그날 하루).
     * 시작과 끝은 둘 다 하루 종일이거나 둘 다 시각이어야 한다.
     */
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

    /** 일정의 시작 · 끝. 하루 종일 일정의 끝은 포함하는 마지막 날로 바꿔 둔다 */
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
        private val SHOWN: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        private val RFC3339: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")
        private val DEFAULT_LENGTH: Duration = Duration.ofHours(1)
        private const val DEFAULT_DAYS = 7L
        private const val MAX_DAYS = 92L
        private const val MAX_RESULTS = 250

        /** 명령어 목록에 보여 주는 id 앞글자 수 */
        const val SHORT_ID = 6

        /** 구글은 초까지 있어야 받는다 (OffsetDateTime.toString 은 0초를 뺀다) */
        private fun rfc3339(time: LocalDateTime): String = time.atZone(ZONE).format(RFC3339)

        /** 주소(쿼리)에 넣는 시각은 UTC "Z" 로: "+09:00" 의 + 가 인코딩되지 않아 공백으로 읽힌다 */
        private fun utc(time: LocalDateTime): String = time.atZone(ZONE).toInstant().toString()

        private fun date(text: String): LocalDate = try {
            LocalDate.parse(text.trim())
        } catch (_: DateTimeParseException) {
            botError("날짜는 yyyy-MM-dd 로 줘라옹: $text")
        }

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

/** 시각은 한국 시간 "yyyy-MM-dd HH:mm", 하루 종일이면 "yyyy-MM-dd" (끝은 포함하는 마지막 날) */
data class CalendarEventView(
    val id: String,
    val title: String,
    val start: String,
    val end: String,
    val allDay: Boolean,
    val location: String?,
    val memo: String?,
)
