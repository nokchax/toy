package com.nokchax.toy.external.web

import com.nokchax.toy.common.calendar.CalendarEventView
import com.nokchax.toy.common.calendar.CalendarService
import com.nokchax.toy.common.calendar.GoogleEventList
import com.nokchax.toy.common.exception.BotException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.timeout
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

class CalendarEventsTest {
    private val december = YearMonth.of(2026, 12)
    private val event = CalendarEventView("a", "치과", "2026-12-02 15:00", "2026-12-02 16:00", false, null, null)

    /** 시각을 옮길 수 있는 시계 */
    private class MovableClock(var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.ofHours(9)

        override fun withZone(zone: ZoneId?): Clock = this

        override fun instant(): Instant = now
    }

    @Test
    fun `받아 둔 일정은 바로 쓰고, 오래됐으면 보여 주면서 뒤에서 새로 받고, 너무 오래됐으면 기다린다`() {
        val service = mock(CalendarService::class.java)
        val newer = event.copy(title = "치과 (옮김)")
        `when`(service.list("2026-11-29", "2027-01-02", null)).thenReturn(listOf(event), listOf(newer), listOf(event))
        val clock = MovableClock(Instant.parse("2026-12-01T09:00:00Z"))
        val events = CalendarEvents(service, clock)

        events.prefetch(december)
        assertThat(events.of(december)).containsExactly(event)
        events.prefetch(december)
        verify(service, times(1)).list("2026-11-29", "2027-01-02", null)

        // 1분이 지나면 예전 것을 바로 보여 주고 뒤에서 새로 받는다
        clock.now = clock.now.plus(CalendarEvents.FRESH)
        assertThat(events.of(december)).containsExactly(event)
        verify(service, timeout(1000).times(2)).list("2026-11-29", "2027-01-02", null)
        await { events.of(december) == listOf(newer) }

        // 30분이 지나면 받을 때까지 기다린다
        clock.now = clock.now.plus(CalendarEvents.STALE)
        assertThat(events.of(december)).containsExactly(event)
        events.close()
    }

    private fun await(condition: () -> Boolean) {
        val until = System.nanoTime() + 1_000_000_000
        while (!condition()) {
            check(System.nanoTime() < until) { "기다리던 상태가 되지 않음" }
            Thread.onSpinWait()
        }
    }

    @Test
    fun `실패는 그대로 알리고 남겨 두지 않는다`() {
        val service = mock(CalendarService::class.java)
        `when`(service.list("2026-11-29", "2027-01-02", null)).thenThrow(BotException("구글 캘린더 설정이 없다옹")).thenReturn(listOf(event))
        val events = CalendarEvents(service, MovableClock(Instant.parse("2026-12-01T09:00:00Z")))

        assertThatThrownBy { events.of(december) }.isInstanceOf(BotException::class.java).hasMessageContaining("설정이 없다옹")
        assertThat(events.of(december)).containsExactly(event)
        events.close()
    }

    @Test
    fun `구글 응답 JSON 을 일정 목록으로 읽는다 (Kotlin 모듈이 없으면 빈 목록으로 읽혔다)`() {
        val json = """{"kind":"calendar#events","items":[{"id":"a","status":"confirmed","summary":"치과","start":{"dateTime":"2026-12-02T15:00:00+09:00"},"end":{"dateTime":"2026-12-02T16:00:00+09:00"}}]}"""

        val list = JacksonJsonHttpMessageConverter().mapper.readValue(json, GoogleEventList::class.java)

        assertThat(list.items.map { it.summary }).containsExactly("치과")
    }
}
