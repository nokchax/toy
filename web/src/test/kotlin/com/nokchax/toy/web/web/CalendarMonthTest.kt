package com.nokchax.toy.web.web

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
        assertThat(page.upcoming).isEmpty()
    }

    @Test
    fun `여러 날 일정은 목록에서 시작 날 묶음에 한 번만 보이고, 달력 칸은 날마다 보이며 그 묶음으로 간다`() {
        val trip = event("공주 여행", "2026-12-05", "2026-12-06", allDay = true, location = "공주")
        val dentist = event("치과", "2026-12-02 15:00", "2026-12-02 16:00")
        val nightEndingAtMidnight = event("야간 근무", "2026-12-03 22:00", "2026-12-05 00:00")

        val page = CalendarMonth.of(december, listOf(dentist, trip, nightEndingAtMidnight), today)

        assertThat(page.count).isEqualTo(3)
        assertThat(page.upcoming.map { it.label }).containsExactly("12월 2일 수요일", "12월 3일 목요일", "12월 5일 토요일")
        assertThat(page.upcoming[0].rows.single()).extracting("time", "title", "sub").containsExactly("15:00–16:00", "치과", "")
        assertThat(page.upcoming[1].rows.single()).extracting("time", "sub").containsExactly("22:00부터", "12/3–12/4")
        assertThat(page.upcoming[2].rows.single()).extracting("time", "sub").containsExactly("하루 종일", "12/5–12/6 · 공주")
        assertThat(cell(page, "2026-12-04")).extracting("titles", "href").containsExactly(listOf("야간 근무"), "#d-2026-12-03")
        assertThat(cell(page, "2026-12-05")).extracting("titles", "href").containsExactly(listOf("공주 여행"), "#d-2026-12-05")
        assertThat(cell(page, "2026-12-06")).extracting("titles", "href").containsExactly(listOf("공주 여행"), "#d-2026-12-05")
    }

    @Test
    fun `여러 날 일정이 걸친 칸은 그 날 일정이 있으면 그 날 묶음으로, 공휴일뿐이면 여러 날 일정 묶음으로 간다`() {
        val vacation = event("휴가", "2026-12-24", "2026-12-26", allDay = true)
        val christmas = event("기독탄신일", "2026-12-25", "2026-12-25", allDay = true).copy(holiday = HolidayKind.PUBLIC)
        val dinner = event("저녁", "2026-12-26 18:00", "2026-12-26 20:00")

        val page = CalendarMonth.of(december, listOf(vacation, christmas, dinner), today)

        assertThat(page.upcoming.map { it.label to it.rows.map { r -> r.title } })
            .containsExactly("12월 24일 목요일" to listOf("휴가"), "12월 25일 금요일" to emptyList(), "12월 26일 토요일" to listOf("저녁"))
        assertThat(cell(page, "2026-12-25").href).isEqualTo("#d-2026-12-24")
        assertThat(cell(page, "2026-12-26").href).isEqualTo("#d-2026-12-26")
    }

    @Test
    fun `지난 달에 시작한 일정은 이 달 첫날 묶음에 한 번 보인다`() {
        val trip = event("출장", "2026-11-28", "2026-12-02", allDay = true)

        val upcoming = CalendarMonth.of(december, listOf(trip), LocalDate.of(2026, 11, 20))
        assertThat(upcoming.upcoming.map { it.label to it.rows.map { r -> r.title } }).containsExactly("12월 1일 화요일" to listOf("출장"))

        val ended = CalendarMonth.of(december, listOf(trip), LocalDate.of(2026, 12, 10))
        assertThat(ended.upcoming).isEmpty()
        assertThat(ended.pastNewestFirst.map { it.label to it.rows.map { r -> r.title } }).containsExactly("12월 1일 화요일" to listOf("출장"))
        assertThat(cell(ended, "2026-12-02").href).isEqualTo("#d-2026-12-01")
    }

    @Test
    fun `공휴일은 빨간 날로 이름만 쓰고 일정 수에 넣지 않으며, 기념일은 색을 바꾸지 않는다`() {
        val christmas = event("기독탄신일", "2026-12-25", "2026-12-25", allDay = true).copy(holiday = HolidayKind.PUBLIC)
        val parents = event("어버이날", "2026-12-03", "2026-12-03", allDay = true).copy(holiday = HolidayKind.OBSERVANCE)
        val dentist = event("치과", "2026-12-03 15:00", "2026-12-03 16:00")

        val page = CalendarMonth.of(december, listOf(christmas, parents, dentist), today)

        assertThat(page.count).isEqualTo(1)
        assertThat(cell(page, "2026-12-25")).extracting("weekday", "holiday", "publicHoliday", "count", "href").containsExactly("sun", "기독탄신일", true, 0, "#d-2026-12-25")
        assertThat(cell(page, "2026-12-03")).extracting("weekday", "holiday", "publicHoliday", "titles").containsExactly("", "어버이날", false, listOf("치과"))
        assertThat(page.upcoming.map { it.label to it.holidays }).containsExactly("12월 3일 목요일" to "어버이날(기념일)", "12월 25일 금요일" to "기독탄신일")
        assertThat(page.upcoming.last().rows).isEmpty()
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
        assertThat(page.upcoming).isEmpty()
        assertThat(cell(page, "2027-01-01")).extracting("titles", "href").containsExactly(listOf("새해"), null)
    }

    @Test
    fun `어제 이전에 끝난 일정은 지난 일정에 최근 날이 위로, 오늘 일정은 위 목록에 남는다`() {
        val midMonth = LocalDate.of(2026, 12, 10)
        val events = listOf(
            event("치과", "2026-12-02 15:00", "2026-12-02 16:00"),
            event("회식", "2026-12-08 19:00", "2026-12-08 21:00"),
            event("워크숍", "2026-12-08", "2026-12-09", allDay = true),
            event("점심", "2026-12-10 12:00", "2026-12-10 13:00"),
            event("공연", "2026-12-20 19:00", "2026-12-20 21:00"),
        )

        val page = CalendarMonth.of(december, events, midMonth)

        assertThat(page.count).isEqualTo(5)
        assertThat(page.upcoming.map { it.label }).containsExactly("12월 10일 목요일", "12월 20일 일요일")
        assertThat(page.pastNewestFirst.map { it.label }).containsExactly("12월 8일 화요일", "12월 2일 수요일")
        assertThat(page.pastNewestFirst[0].rows.map { it.title }).containsExactly("워크숍", "회식")
        assertThat(cell(page, "2026-12-09")).extracting("titles", "href").containsExactly(listOf("워크숍"), "#d-2026-12-08")
        assertThat(cell(page, "2026-12-02").href).isEqualTo("#d-2026-12-02")
    }

    @Test
    fun `진행 중인 여러 날 일정은 오늘 묶음에만 한 번 보이고, 걸친 다른 날 칸은 오늘 묶음으로 간다`() {
        val midMonth = LocalDate.of(2026, 12, 10)
        val trip = event("출장", "2026-12-08", "2026-12-11", allDay = true)
        val dentist = event("치과", "2026-12-09 15:00", "2026-12-09 16:00")

        val page = CalendarMonth.of(december, listOf(trip, dentist), midMonth)

        assertThat(page.upcoming.map { it.label to it.rows.map { r -> r.title } }).containsExactly("12월 10일 목요일" to listOf("출장"))
        assertThat(page.pastNewestFirst.map { it.label to it.rows.map { r -> r.title } }).containsExactly("12월 9일 수요일" to listOf("치과"))
        assertThat(cell(page, "2026-12-08")).extracting("titles", "href").containsExactly(listOf("출장"), "#d-2026-12-10")
        assertThat(cell(page, "2026-12-09").href).isEqualTo("#d-2026-12-09")
        assertThat(cell(page, "2026-12-11")).extracting("titles", "href").containsExactly(listOf("출장"), "#d-2026-12-10")
    }

    @Test
    fun `지난 달을 보면 아직 안 끝난 일정의 칸은 이번 달의 오늘 묶음으로 간다`() {
        val trip = event("출장", "2026-12-30", "2027-01-03", allDay = true)

        val page = CalendarMonth.of(december, listOf(trip), LocalDate.of(2027, 1, 2))

        assertThat(page.upcoming).isEmpty()
        assertThat(page.pastNewestFirst).isEmpty()
        assertThat(cell(page, "2026-12-30").href).isEqualTo("/calendar?month=2027-01#d-2027-01-02")
    }

    @Test
    fun `여러 날 일정이 오늘 묶음에 보일 때 시각은 끝나는 날이면 끝, 가운데 날이면 하루 종일이고, 메모는 첫 줄만 보인다`() {
        val shift = event("야간 근무", "2026-12-08 22:00", "2026-12-10 07:00", location = " ").copy(memo = "교대\n짐 챙기기")

        fun row(day: Int) = CalendarMonth.of(december, listOf(shift), LocalDate.of(2026, 12, day)).upcoming.single().rows.single()

        assertThat(row(8)).extracting("time", "sub", "memo", "initial").containsExactly("22:00부터", "12/8–12/10", "교대", "야")
        assertThat(row(9).time).isEqualTo("하루 종일")
        assertThat(row(10).time).isEqualTo("07:00까지")
    }

    @Test
    fun `지난 일정이 없으면 지난 목록은 비고, 지난 달을 보면 모두 지난 일정이다`() {
        val dentist = event("치과", "2026-12-02 15:00", "2026-12-02 16:00")

        assertThat(CalendarMonth.of(december, listOf(dentist), today).pastNewestFirst).isEmpty()

        val later = CalendarMonth.of(december, listOf(dentist), LocalDate.of(2027, 1, 5))
        assertThat(later.upcoming).isEmpty()
        assertThat(later.pastNewestFirst.map { it.label }).containsExactly("12월 2일 수요일")
    }
}
