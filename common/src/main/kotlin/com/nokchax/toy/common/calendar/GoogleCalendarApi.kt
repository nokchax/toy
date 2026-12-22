package com.nokchax.toy.common.calendar

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonInclude
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.service.annotation.DeleteExchange
import org.springframework.web.service.annotation.GetExchange
import org.springframework.web.service.annotation.HttpExchange
import org.springframework.web.service.annotation.PatchExchange
import org.springframework.web.service.annotation.PostExchange
import java.time.LocalDate

@HttpExchange(accept = ["application/json"])
interface GoogleCalendarApi {
    /** singleEvents=true 면 반복 일정을 회차마다 펼쳐 준다 (orderBy=startTime 은 이때만 된다) */
    @GetExchange("/calendars/{calendarId}/events")
    fun list(
        @PathVariable calendarId: String,
        @RequestParam timeMin: String,
        @RequestParam timeMax: String,
        @RequestParam(required = false) q: String?,
        @RequestParam singleEvents: Boolean,
        @RequestParam orderBy: String,
        @RequestParam maxResults: Int,
        @RequestParam timeZone: String,
    ): GoogleEventList

    @GetExchange("/calendars/{calendarId}/events/{eventId}")
    fun get(@PathVariable calendarId: String, @PathVariable eventId: String): GoogleEvent

    @PostExchange("/calendars/{calendarId}/events", contentType = "application/json")
    fun insert(@PathVariable calendarId: String, @RequestBody event: GoogleEvent): GoogleEvent

    @PatchExchange("/calendars/{calendarId}/events/{eventId}", contentType = "application/json")
    fun patch(@PathVariable calendarId: String, @PathVariable eventId: String, @RequestBody fields: Map<String, Any?>): GoogleEvent

    @DeleteExchange("/calendars/{calendarId}/events/{eventId}")
    fun delete(@PathVariable calendarId: String, @PathVariable eventId: String)
}

data class GoogleEventList(val items: List<GoogleEvent> = emptyList())

@JsonInclude(JsonInclude.Include.NON_NULL)
data class GoogleEvent(
    val id: String? = null,
    val summary: String? = null,
    val description: String? = null,
    val location: String? = null,
    val start: GoogleEventTime? = null,
    val end: GoogleEventTime? = null,
    val status: String? = null,
) {
    @get:JsonIgnore
    val cancelled: Boolean get() = status == "cancelled"
}

/** 하루 종일이면 date(yyyy-MM-dd, 끝은 다음 날), 아니면 dateTime(RFC3339) */
@JsonInclude(JsonInclude.Include.NON_NULL)
data class GoogleEventTime(
    val date: String? = null,
    val dateTime: String? = null,
    val timeZone: String? = null,
)

private const val MAX_RESULTS = 250

/** [from] 부터 [until] 전날까지의 일정. 반복 일정은 회차마다 펼친다 */
internal fun GoogleCalendarApi.events(calendarId: String, from: LocalDate, until: LocalDate, query: String?): List<GoogleEvent> = list(
    calendarId = calendarId,
    timeMin = startOfDayUtc(from),
    timeMax = startOfDayUtc(until),
    q = query,
    singleEvents = true,
    orderBy = "startTime",
    maxResults = MAX_RESULTS,
    timeZone = CALENDAR_ZONE.id,
).items.filter { !it.cancelled }

/** 주소(쿼리)에 넣는 시각은 UTC "Z" 로: "+09:00" 의 + 가 인코딩되지 않아 공백으로 읽힌다 */
private fun startOfDayUtc(date: LocalDate): String = date.atStartOfDay(CALENDAR_ZONE).toInstant().toString()
