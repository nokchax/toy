package com.nokchax.toy.external.web

import com.nokchax.toy.common.calendar.CalendarEventView
import com.nokchax.toy.common.calendar.HolidayKind
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.YearMonth

class CalendarMonthTest {
    private val december = YearMonth.of(2026, 12)
    private val today = LocalDate.of(2026, 12, 1)

    private fun event(title: String, start: String, end: String, allDay: Boolean = false, location: String? = null) = CalendarEventView(title, title, start, end, allDay, location, null)

    private fun cell(page: CalendarMonth, date: String) = page.weeks.flatten().single { it.anchor == "d-$date" }

    @Test
    fun `달력은 그 달 1일이 든 주의 일요일부터 말일이 든 주의 토요일까지`() {
        assertThat(CalendarMonth.gridRange(december)).isEqualTo(LocalDate.of(2026, 11, 29) to LocalDate.of(2027, 1, 2))

        val page = CalendarMonth.of(december, emptyList(), today)

        assertThat(page.weeks).hasSize(5).allSatisfy { assertThat(it).hasSize(7) }
        assertThat(cell(page, "2026-11-29")).extracting("inMonth", "weekday").containsExactly(false, "sun")
        assertThat(cell(page, "2026-12-01").today).isTrue()
        assertThat(page.agenda).isEmpty()
    }

    @Test
    fun `여러 날 일정은 걸친 날마다 보이고, 시작 · 끝 날에만 시각을 쓴다`() {
        val trip = event("공주 여행", "2026-12-05", "2026-12-06", allDay = true, location = "공주")
        val dentist = event("치과", "2026-12-02 15:00", "2026-12-02 16:00")
        val night = event("야간 근무", "2026-12-03 22:00", "2026-12-05 00:00")

        val page = CalendarMonth.of(december, listOf(dentist, trip, night), today)

        assertThat(page.count).isEqualTo(3)
        assertThat(page.agenda.map { it.label }).containsExactly("12월 2일 수요일", "12월 3일 목요일", "12월 4일 금요일", "12월 5일 토요일", "12월 6일 일요일")
        assertThat(page.agenda[0].rows.single()).extracting("time", "title", "sub").containsExactly("15:00–16:00", "치과", "")
        assertThat(page.agenda[1].rows.single().time).isEqualTo("22:00부터")
        // 자정에 끝나면 그 날(12/5)에는 없다
        assertThat(page.agenda[2].rows.single()).extracting("time", "sub").containsExactly("00:00까지", "12/3–12/4")
        assertThat(page.agenda[3].rows.single()).extracting("time", "sub").containsExactly("하루 종일", "12/5–12/6 · 공주")
        assertThat(cell(page, "2026-12-06").titles).containsExactly("공주 여행")
    }

    @Test
    fun `공휴일은 빨간 날로 이름만 쓰고 일정 수에 넣지 않으며, 기념일은 색을 바꾸지 않는다`() {
        val christmas = event("기독탄신일", "2026-12-25", "2026-12-25", allDay = true).copy(holiday = HolidayKind.PUBLIC)
        val parents = event("어버이날", "2026-12-03", "2026-12-03", allDay = true).copy(holiday = HolidayKind.OBSERVANCE)
        val dentist = event("치과", "2026-12-03 15:00", "2026-12-03 16:00")

        val page = CalendarMonth.of(december, listOf(christmas, parents, dentist), today)

        assertThat(page.count).isEqualTo(1)
        assertThat(cell(page, "2026-12-25")).extracting("weekday", "holiday", "publicHoliday", "count", "linked").containsExactly("sun", "기독탄신일", true, 0, true)
        assertThat(cell(page, "2026-12-03")).extracting("weekday", "holiday", "publicHoliday", "titles").containsExactly("", "어버이날", false, listOf("치과"))
        assertThat(page.agenda.map { it.label to it.holidays }).containsExactly("12월 3일 목요일" to "어버이날(기념일)", "12월 25일 금요일" to "기독탄신일")
        assertThat(page.agenda.last().rows).isEmpty()
    }

    @Test
    fun `달력 칸에는 하루 종일 일정을 먼저, 두 개까지 이름을 쓰고 나머지는 개수만`() {
        val events = listOf(
            event("회의", "2026-12-10 10:00", "2026-12-10 11:00"),
            event("점심", "2026-12-10 12:00", "2026-12-10 13:00"),
            event("휴가", "2026-12-10", "2026-12-10", allDay = true),
        )

        val cell = cell(CalendarMonth.of(december, events, today), "2026-12-10")

        assertThat(cell.titles).containsExactly("휴가", "회의")
        assertThat(cell.more).isEqualTo(1)
        assertThat(cell.count).isEqualTo(3)
    }

    @Test
    fun `달력에 보이는 옆 달 일정은 이 달 개수 · 목록에 넣지 않는다`() {
        val page = CalendarMonth.of(december, listOf(event("새해", "2027-01-01", "2027-01-01", allDay = true)), today)

        assertThat(page.count).isZero()
        assertThat(page.agenda).isEmpty()
        assertThat(cell(page, "2027-01-01").titles).containsExactly("새해")
    }
}
