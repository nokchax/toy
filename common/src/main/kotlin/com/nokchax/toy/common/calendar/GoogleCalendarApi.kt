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

/** Google Calendar API v3 일정(events). 인증 헤더는 CalendarConfig 의 인터셉터가 붙인다 */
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

    /** 넘긴 필드만 바꾼다. 하루 종일 ↔ 시각 전환은 start · end 의 date / dateTime 중 안 쓰는 쪽을 null 로 넘긴다 */
    @PatchExchange("/calendars/{calendarId}/events/{eventId}", contentType = "application/json")
    fun patch(@PathVariable calendarId: String, @PathVariable eventId: String, @RequestBody fields: Map<String, Any?>): GoogleEvent

    @DeleteExchange("/calendars/{calendarId}/events/{eventId}")
    fun delete(@PathVariable calendarId: String, @PathVariable eventId: String)
}

data class GoogleEventList(val items: List<GoogleEvent> = emptyList())

/** 알림(reminders)은 넘기지 않는다 → 캘린더 기본 알림을 쓴다 */
@JsonInclude(JsonInclude.Include.NON_NULL)
data class GoogleEvent(
    val id: String? = null,
    val summary: String? = null,
    val description: String? = null,
    val location: String? = null,
    val start: GoogleEventTime? = null,
    val end: GoogleEventTime? = null,
    /** confirmed | tentative | cancelled */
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
