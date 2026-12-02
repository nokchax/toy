package com.nokchax.toy.bot.calendar

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.common.calendar.CalendarProperties
import com.nokchax.toy.common.calendar.CalendarService
import com.nokchax.toy.common.calendar.GoogleCalendarApi
import com.nokchax.toy.common.calendar.GoogleEvent
import com.nokchax.toy.common.calendar.GoogleEventList
import com.nokchax.toy.common.calendar.GoogleEventTime
import com.nokchax.toy.common.exception.BotException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import org.springframework.web.client.HttpClientErrorException
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class CalendarHandlerTest {
    /** 구글 대신 메모리. id 는 구글처럼 긴 글 */
    private class FakeApi : GoogleCalendarApi {
        val events = linkedMapOf<String, GoogleEvent>()

        /** 공휴일 캘린더(공휴일 + 기념일)의 일정. 법정 공휴일 캘린더는 비어 있다 */
        val holidays = mutableListOf<GoogleEvent>()

        override fun list(calendarId: String, timeMin: String, timeMax: String, q: String?, singleEvents: Boolean, orderBy: String, maxResults: Int, timeZone: String) = when {
            calendarId.contains(".official#holiday") -> GoogleEventList()
            calendarId.contains("#holiday") -> GoogleEventList(holidays)
            else -> GoogleEventList(events.values.filter { q == null || it.summary!!.contains(q) })
        }

        override fun get(calendarId: String, eventId: String) = events[eventId] ?: throw HttpClientErrorException(HttpStatus.NOT_FOUND)

        override fun insert(calendarId: String, event: GoogleEvent) = event.copy(id = "ev${events.size + 1}abcdefghijklmnopqrstu").also { events[it.id!!] = it }

        override fun patch(calendarId: String, eventId: String, fields: Map<String, Any?>): GoogleEvent {
            val old = get(calendarId, eventId)
            fun time(key: String) = (fields[key] as? Map<*, *>)?.let { GoogleEventTime(it["date"] as String?, it["dateTime"] as String?, it["timeZone"] as String?) }
            return old.copy(summary = fields["summary"] as String? ?: old.summary, start = time("start") ?: old.start, end = time("end") ?: old.end).also { events[eventId] = it }
        }

        override fun delete(calendarId: String, eventId: String) {
            events.remove(eventId)
        }
    }

    private val api = FakeApi()

    // 2026-12-01(화) 12:00 KST
    private val clock = Clock.fixed(Instant.parse("2026-12-01T03:00:00Z"), ZoneId.of("Asia/Seoul"))
    private val handler = CalendarHandler(CalendarService(api, CalendarProperties(calendarId = "me@example.com", serviceAccountKey = "key"), clock), clock)

    private fun request(text: String) = BotRequest.parse(text, chatId = 1)!!.shift()

    @Test
    fun `날짜 · 기간 · 시각 글을 읽는다`() {
        val today = LocalDate.of(2026, 12, 1)
        assertThat(CalendarArgs.date("내일", today, future = true)).isEqualTo("2026-12-02")
        assertThat(CalendarArgs.date("1/5", today, future = true)).isEqualTo("2027-01-05")
        assertThat(CalendarArgs.date("11/20", today, future = false)).isEqualTo("2026-11-20")
        assertThat(CalendarArgs.date("치과", today, future = true)).isNull()
        assertThat(CalendarArgs.dates("12/30~1/2", today, future = true)).isEqualTo(LocalDate.of(2026, 12, 30) to LocalDate.of(2027, 1, 2))
        assertThat(CalendarArgs.times("15:00-16:30")).isEqualTo(LocalTime.of(15, 0) to LocalTime.of(16, 30))
        assertThat(CalendarArgs.times("9시30분")).isEqualTo(LocalTime.of(9, 30) to null)
        assertThat(CalendarArgs.times("15")).isNull()
        assertThatThrownBy { CalendarArgs.times("25:00") }.isInstanceOf(BotException::class.java)
    }

    @Test
    fun `등록하면 시각 · 제목을 보여 주고, 시각이 없으면 하루 종일이다`() {
        val timed = handler.add(request("/cal add 내일 15:00 치과 정기 검진"))
        val allDay = handler.add(request("/cal add 12/24~12/26 제주 여행"))

        assertThat(timed.text).isEqualTo("✅ 등록했다옹\n12/2(수) 15:00~16:00 치과 정기 검진 [ev1abc]")
        assertThat(allDay.text).contains("12/24(목) ~12/26(토) 제주 여행")
        assertThat(timed.buttons.flatten().map { it.callback }).containsExactly("/cal del ev1abcdefghijklmnopqrstu", "/cal 2026-12-02")
        assertThatThrownBy { handler.add(request("/cal add 치과")) }.hasMessageContaining("/cal add")
    }

    @Test
    fun `목록에 공휴일 · 기념일이 그 날 맨 앞에 나오고, 지우기 버튼은 없다`() {
        fun day(title: String, date: String, next: String, description: String) = GoogleEvent(id = "h$date", summary = title, description = description, start = GoogleEventTime(date = date), end = GoogleEventTime(date = next))
        api.holidays += day("어버이날", "2026-12-03", "2026-12-04", "기념일")
        api.holidays += day("대체공휴일", "2026-12-04", "2026-12-05", "공휴일")
        handler.add(request("/cal add 12/3 15:00 치과"))

        val week = handler.list(request("/cal"))

        assertThat(week.text).contains("12/3(목)\n- 🎗 어버이날 (기념일)\n- 15:00~16:00 치과 [ev1abc]", "12/4(금)\n- 🎌 대체공휴일")
        assertThat(week.buttons.flatten().map { it.text }).containsExactly("🗑 12/3(목) 치과")
    }

    @Test
    fun `목록은 날짜별로 묶고 일정마다 지우기 버튼을 준다`() {
        handler.add(request("/cal add 12/3 23:00-01:00 야간 작업"))
        handler.add(request("/cal add 12/2 15:00 치과"))

        val week = handler.list(request("/cal"))

        assertThat(week.text).startsWith("📅 12/1(화) ~ 12/7(월)").contains("12/3(목)\n- 23:00~12/4(금) 01:00 야간 작업 [ev1abc]", "12/2(수)\n- 15:00~16:00 치과 [ev2abc]")
        assertThat(week.buttons.flatten().map { it.text }).containsExactly("🗑 12/2(수) 치과", "🗑 12/3(목) 야간 작업")
        assertThat(handler.find(request("/cal find 치과")).text).contains("\"치과\"", "치과 [ev2abc]").doesNotContain("야간")
        assertThat(handler.list(BotRequest.parse("/cal 내일", chatId = 1)!!).text).startsWith("📅 12/2(수)\n")
    }

    @Test
    fun `id 앞글자로 옮기면 원래 시각과 길이를 유지한다`() {
        handler.add(request("/cal add 12/2 15:00-16:30 회의"))

        val moved = handler.move(request("/cal mv ev1abc 12/4"))

        assertThat(moved.text).isEqualTo("✅ 옮겼다옹\n12/4(금) 15:00~16:30 회의 [ev1abc]")
        assertThat(handler.move(request("/cal mv ev1abc 12/4 10:00")).text).contains("12/4(금) 10:00~11:30 회의")
        assertThat(handler.rename(request("/cal rename ev1abc 주간 회의")).text).contains("10:00~11:30 주간 회의")
        assertThatThrownBy { handler.move(request("/cal mv zzz 12/4")) }.hasMessageContaining("[zzz] 로 시작하는 일정이 없다옹")
    }

    @Test
    fun `지우기는 묻지 않고 바로 지운다 (목록 버튼은 전체 id)`() {
        handler.add(request("/cal add 12/2 15:00 치과"))
        handler.add(request("/cal add 12/3 10:00 회의"))

        assertThat(handler.delete(request("/cal del ev1abc")).text).startsWith("🗑 지웠다옹\n12/2(수) 15:00~16:00 치과")
        assertThat(handler.delete(request("/cal del ev2abcdefghijklmnopqrstu")).text).contains("회의")
        assertThat(api.events).isEmpty()
        assertThatThrownBy { handler.delete(request("/cal del ev2abcdefghijklmnopqrstu")) }.hasMessageContaining("없는 일정")
    }
}
