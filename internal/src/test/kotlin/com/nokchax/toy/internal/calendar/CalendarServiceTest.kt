package com.nokchax.toy.internal.calendar

import com.nokchax.toy.common.exception.BotException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import org.springframework.web.client.HttpClientErrorException
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class CalendarServiceTest {
    /** 구글 대신 메모리에 일정을 두고, 받은 요청을 남긴다 */
    private class FakeApi : GoogleCalendarApi {
        val events = linkedMapOf<String, GoogleEvent>()
        val calls = mutableListOf<String>()
        var lastList: List<Any?> = emptyList()
        var lastPatch: Map<String, Any?> = emptyMap()

        override fun list(calendarId: String, timeMin: String, timeMax: String, q: String?, singleEvents: Boolean, orderBy: String, maxResults: Int, timeZone: String): GoogleEventList {
            lastList = listOf(calendarId, timeMin, timeMax, q)
            return GoogleEventList(events.values.toList())
        }

        override fun get(calendarId: String, eventId: String) = events[eventId] ?: throw HttpClientErrorException(HttpStatus.NOT_FOUND)

        override fun insert(calendarId: String, event: GoogleEvent): GoogleEvent {
            calls += "insert $calendarId"
            return event.copy(id = "e${events.size + 1}").also { events[it.id!!] = it }
        }

        override fun patch(calendarId: String, eventId: String, fields: Map<String, Any?>): GoogleEvent {
            lastPatch = fields
            val old = get(calendarId, eventId)
            fun time(key: String, fallback: GoogleEventTime?) = (fields[key] as? Map<*, *>)?.let { GoogleEventTime(it["date"] as String?, it["dateTime"] as String?, it["timeZone"] as String?) } ?: fallback
            return old.copy(
                summary = fields["summary"] as String? ?: old.summary,
                description = if ("description" in fields) fields["description"] as String? else old.description,
                start = time("start", old.start),
                end = time("end", old.end),
            ).also { events[eventId] = it }
        }

        override fun delete(calendarId: String, eventId: String) {
            calls += "delete $eventId"
            events.remove(eventId)
        }
    }

    private val api = FakeApi()
    private val clock = Clock.fixed(Instant.parse("2026-12-01T03:00:00Z"), ZoneId.of("Asia/Seoul"))
    private val service = CalendarService(api, CalendarProperties(calendarId = "me@example.com", serviceAccountKey = "key"), clock)

    @Test
    fun `시각 일정은 한국 시간으로 넣고, 끝이 없으면 1시간이다`() {
        val added = service.add("치과", "2026-12-02T15:00", null, "강남", null)

        val stored = api.events.getValue(added.id)
        assertThat(stored.start).isEqualTo(GoogleEventTime(dateTime = "2026-12-02T15:00:00+09:00", timeZone = "Asia/Seoul"))
        assertThat(stored.end!!.dateTime).isEqualTo("2026-12-02T16:00:00+09:00")
        assertThat(stored.description).isNull()
        assertThat(added).isEqualTo(CalendarEventView(added.id, "치과", "2026-12-02 15:00", "2026-12-02 16:00", false, "강남", null))
        assertThat(api.calls).containsExactly("insert me@example.com")
    }

    @Test
    fun `하루 종일 일정은 끝 날짜를 포함하고, 구글에는 다음 날로 넣는다`() {
        val added = service.add("제주 여행", "2026-12-24", "2026-12-26", null, "비행기 9시")

        assertThat(api.events.getValue(added.id).end).isEqualTo(GoogleEventTime(date = "2026-12-27"))
        assertThat(added.start).isEqualTo("2026-12-24")
        assertThat(added.end).isEqualTo("2026-12-26")
        assertThat(added.allDay).isTrue()
    }

    @Test
    fun `잘못된 시각 · 순서 · 형식이 섞이면 거절한다`() {
        assertThatThrownBy { service.add("a", "내일 3시", null, null, null) }.isInstanceOf(BotException::class.java).hasMessageContaining("yyyy-MM-ddTHH:mm")
        assertThatThrownBy { service.add("a", "2026-12-02T15:00", "2026-12-02T14:00", null, null) }.hasMessageContaining("뒤여야")
        assertThatThrownBy { service.add("a", "2026-12-02", "2026-12-02T14:00", null, null) }.hasMessageContaining("날짜(yyyy-MM-dd)")
        assertThatThrownBy { service.add(" ", "2026-12-02", null, null, null) }.hasMessageContaining("제목")
    }

    @Test
    fun `목록은 기본으로 오늘부터 7일을 한국 시간 하루 단위로 묻는다`() {
        service.add("치과", "2026-12-02T15:00", null, null, null)

        val events = service.list(null, null, " ")

        assertThat(api.lastList).containsExactly("me@example.com", "2026-11-30T15:00:00Z", "2026-12-07T15:00:00Z", null)
        assertThat(events.map { it.title }).containsExactly("치과")
        assertThatThrownBy { service.list("2026-12-01", "2027-06-01", null) }.hasMessageContaining("92일")
    }

    @Test
    fun `시작만 바꾸면 길이를 유지하고, 메모를 비우면 지운다`() {
        val added = service.add("회의", "2026-12-02T15:00", "2026-12-02T16:30", null, "자료")

        val moved = service.update(added.id, null, "2026-12-03T10:00", null, null, "")

        assertThat(moved.start).isEqualTo("2026-12-03 10:00")
        assertThat(moved.end).isEqualTo("2026-12-03 11:30")
        assertThat(moved.memo).isEmpty()
        // 시각 → 시각이어도 date 는 null 로 넘겨 남은 값을 지운다
        assertThat(api.lastPatch["start"]).isEqualTo(mapOf("date" to null, "dateTime" to "2026-12-03T10:00:00+09:00", "timeZone" to "Asia/Seoul"))
    }

    @Test
    fun `시각 일정을 하루 종일로 바꿀 수 있다`() {
        val added = service.add("회의", "2026-12-02T15:00", null, null, null)

        val changed = service.update(added.id, "워크숍", "2026-12-05", null, null, null)

        assertThat(changed).extracting("title", "start", "end", "allDay").containsExactly("워크숍", "2026-12-05", "2026-12-05", true)
        assertThat(api.lastPatch["end"]).isEqualTo(mapOf("date" to "2026-12-06", "dateTime" to null, "timeZone" to null))
    }

    @Test
    fun `지우면 지운 일정을 돌려주고, 없는 일정은 이유를 준다`() {
        val added = service.add("치과", "2026-12-02T15:00", null, null, null)

        assertThat(service.delete(added.id).title).isEqualTo("치과")
        assertThat(api.events).isEmpty()
        assertThatThrownBy { service.delete("nope") }.isInstanceOf(BotException::class.java).hasMessageContaining("없는 일정")
        assertThatThrownBy { service.update(added.id, null, null, null, null, null) }.hasMessageContaining("바꿀 것이 없다")
    }

    @Test
    fun `설정이 없으면 구글을 부르지 않고 거절한다`() {
        val empty = CalendarService(api, CalendarProperties(), clock)

        assertThatThrownBy { empty.list(null, null, null) }.isInstanceOf(BotException::class.java).hasMessageContaining("설정이 없다")
        assertThat(api.lastList).isEmpty()
    }
}
