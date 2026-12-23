package com.nokchax.toy.common.calendar

import org.springframework.http.HttpStatus
import org.springframework.web.client.HttpClientErrorException

/** 일정을 메모리에 두는 구글 캘린더. [holidays] 에 없는 공휴일 캘린더는 없는 캘린더(404)로 답한다 */
class FakeGoogleCalendarApi : GoogleCalendarApi {
    val events = linkedMapOf<String, GoogleEvent>()
    val holidays = mutableMapOf<String, List<GoogleEvent>>()

    val calls = mutableListOf<String>()
    val holidayCalls = mutableListOf<String>()
    var lastList: List<Any?> = emptyList()
    var lastPatch: Map<String, Any?> = emptyMap()

    override fun list(calendarId: String, timeMin: String, timeMax: String, q: String?, singleEvents: Boolean, orderBy: String, maxResults: Int, timeZone: String): GoogleEventList {
        if (calendarId.contains("#holiday")) {
            holidayCalls += "$calendarId $timeMin"
            return GoogleEventList(holidays[calendarId] ?: throw notFound())
        }
        lastList = listOf(calendarId, timeMin, timeMax, q)
        return GoogleEventList(events.values.filter { q == null || it.summary!!.contains(q) })
    }

    override fun get(calendarId: String, eventId: String) = events[eventId] ?: throw notFound()

    override fun insert(calendarId: String, event: GoogleEvent): GoogleEvent {
        calls += "insert $calendarId"
        return event.copy(id = "ev${events.size + 1}abcdefghijklmnopqrstu").also { events[it.id!!] = it }
    }

    override fun patch(calendarId: String, eventId: String, fields: Map<String, Any?>): GoogleEvent {
        lastPatch = fields
        val old = get(calendarId, eventId)
        return old.copy(
            summary = fields["summary"] as String? ?: old.summary,
            description = if ("description" in fields) fields["description"] as String? else old.description,
            start = timeOf(fields["start"]) ?: old.start,
            end = timeOf(fields["end"]) ?: old.end,
        ).also { events[eventId] = it }
    }

    override fun delete(calendarId: String, eventId: String) {
        calls += "delete $eventId"
        events.remove(eventId)
    }

    private fun timeOf(field: Any?): GoogleEventTime? = (field as? Map<*, *>)
        ?.let { GoogleEventTime(it["date"] as String?, it["dateTime"] as String?, it["timeZone"] as String?) }

    private fun notFound() = HttpClientErrorException(HttpStatus.NOT_FOUND)
}
