package com.nokchax.toy.external.web

import com.nokchax.toy.common.calendar.CalendarEventView
import com.nokchax.toy.common.calendar.HolidayKind
import com.nokchax.toy.common.exception.BotException
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

private val log = KotlinLogging.logger {}

/** 캘린더 화면 (읽기 전용): 한 달 달력 + 날짜별 일정. 일정 등록 · 수정은 텔레그램 /cal 이나 그냥 말로 한다 */
@Controller
class CalendarPageController(
    private val calendarEvents: CalendarEvents,
    private val clock: Clock,
) {
    @GetMapping("/calendar")
    fun calendar(@RequestParam(required = false) month: String?, model: Model): String {
        val today = LocalDate.now(clock)
        val selected = month?.let { runCatching { YearMonth.parse(it) }.getOrNull() } ?: YearMonth.from(today)
        val events = try {
            calendarEvents.of(selected)
        } catch (e: BotException) {
            model.addAttribute("error", e.message)
            emptyList()
        } catch (e: RuntimeException) {
            log.warn(e) { "calendar page: failed to load events" }
            model.addAttribute("error", "일정을 불러오지 못했어요. 잠시 뒤 다시 열어 주세요.")
            emptyList()
        }
        val page = CalendarMonth.of(selected, events, today)

        model.addAttribute("title", "${selected.year}년 ${selected.monthValue}월")
        model.addAttribute("prevMonth", selected.minusMonths(1).toString())
        model.addAttribute("nextMonth", selected.plusMonths(1).toString())
        model.addAttribute("thisMonth", YearMonth.from(today).takeIf { it != selected }?.toString())
        model.addAttribute("page", page)
        return "calendar"
    }
}

/** 한 달 달력 (일요일부터 6줄 이하) + 이 달 날짜별 일정 */
data class CalendarMonth(
    val weekdays: List<String>,
    val weeks: List<List<DayCell>>,
    val agenda: List<AgendaDay>,
    val count: Int,
) {
    companion object {
        private val TIME = DateTimeFormatter.ofPattern("HH:mm")
        private val SHOWN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

        /** 달력 칸에 이름을 쓰는 일정 수. 나머지는 "+N" */
        private const val CELL_TITLES = 2

        /** 달력에 보이는 첫날(그 달 1일이 든 주의 일요일) ~ 마지막 날(말일이 든 주의 토요일) */
        fun gridRange(month: YearMonth): Pair<LocalDate, LocalDate> = month.atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY)) to
            month.atEndOfMonth().with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))

        fun of(month: YearMonth, events: List<CalendarEventView>, today: LocalDate): CalendarMonth {
            val (first, last) = gridRange(month)
            // 공휴일 · 기념일은 일정 수에 넣지 않고 날짜 옆에 이름만 쓴다 (공휴일이 먼저)
            val (holidays, mine) = events.partition { it.holiday != null }
            val spans = mine.map { Span.of(it) }.sortedWith(compareBy({ !it.allDay }, { it.start }))
            val holidaySpans = holidays.map { Span.of(it) }.sortedBy { it.event.holiday }
            val days = generateSequence(first) { it.plusDays(1) }.takeWhile { !it.isAfter(last) }.toList()
            val byDay = days.associateWith { day -> spans.filter { it.covers(day) } }
            val holidaysByDay = days.associateWith { day -> holidaySpans.filter { it.covers(day) }.map { it.event } }

            val cells = byDay.map { (day, list) ->
                val dayHolidays = holidaysByDay.getValue(day)
                DayCell(
                    day = day.dayOfMonth,
                    anchor = anchor(day),
                    inMonth = YearMonth.from(day) == month,
                    today = day == today,
                    weekday = when {
                        day.dayOfWeek == DayOfWeek.SUNDAY || dayHolidays.any { it.holiday == HolidayKind.PUBLIC } -> "sun"
                        day.dayOfWeek == DayOfWeek.SATURDAY -> "sat"
                        else -> ""
                    },
                    titles = list.take(CELL_TITLES).map { it.event.title },
                    more = (list.size - CELL_TITLES).coerceAtLeast(0),
                    count = list.size,
                    holiday = dayHolidays.firstOrNull()?.title,
                    publicHoliday = dayHolidays.firstOrNull()?.holiday == HolidayKind.PUBLIC,
                )
            }
            val agenda = byDay.filter { (day, list) -> YearMonth.from(day) == month && (list.isNotEmpty() || holidaysByDay.getValue(day).isNotEmpty()) }.map { (day, list) ->
                val dayHolidays = holidaysByDay.getValue(day)
                AgendaDay(
                    label = "${day.monthValue}월 ${day.dayOfMonth}일 ${day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.KOREAN)}",
                    anchor = anchor(day),
                    today = day == today,
                    rows = list.map { it.row(day) },
                    holidays = dayHolidays.joinToString(" · ") { if (it.holiday == HolidayKind.PUBLIC) it.title else "${it.title}(기념일)" }.ifEmpty { null },
                    publicHoliday = dayHolidays.any { it.holiday == HolidayKind.PUBLIC },
                )
            }
            return CalendarMonth(
                weekdays = listOf("일", "월", "화", "수", "목", "금", "토"),
                weeks = cells.chunked(7),
                agenda = agenda,
                count = spans.count { it.touches(month) },
            )
        }

        private fun anchor(day: LocalDate) = "d-$day"

        /** 일정이 걸친 날짜 범위. 시각 일정이 자정에 끝나면 그 날은 빼고, 하루 종일 일정의 끝은 포함하는 마지막 날 */
        private data class Span(val event: CalendarEventView, val allDay: Boolean, val start: LocalDateTime, val end: LocalDateTime) {
            val firstDay: LocalDate get() = start.toLocalDate()
            val lastDay: LocalDate
                get() = when {
                    allDay -> end.toLocalDate()
                    end.toLocalTime() == LocalTime.MIDNIGHT && end.isAfter(start) -> end.toLocalDate().minusDays(1)
                    else -> end.toLocalDate()
                }.let { if (it.isBefore(firstDay)) firstDay else it }

            fun covers(day: LocalDate) = !day.isBefore(firstDay) && !day.isAfter(lastDay)

            fun touches(month: YearMonth) = !month.atEndOfMonth().isBefore(firstDay) && !month.atDay(1).isAfter(lastDay)

            /** 그 날 목록에 쓸 한 줄. 여러 날에 걸치면 시작 · 끝 날에만 시각을 쓴다 */
            fun row(day: LocalDate): AgendaRow {
                val multiDay = firstDay != lastDay
                val time = when {
                    allDay -> "하루 종일"
                    !multiDay -> "${start.format(TIME)}–${end.format(TIME)}"
                    day == firstDay -> "${start.format(TIME)}부터"
                    day == lastDay -> "${end.format(TIME)}까지"
                    else -> "하루 종일"
                }
                val period = if (multiDay) "${firstDay.monthValue}/${firstDay.dayOfMonth}–${lastDay.monthValue}/${lastDay.dayOfMonth}" else null
                return AgendaRow(
                    time = time,
                    title = event.title,
                    initial = event.title.trim().take(1).ifEmpty { "?" },
                    sub = listOfNotNull(period, event.location?.takeIf { it.isNotBlank() }).joinToString(" · "),
                    memo = event.memo?.takeIf { it.isNotBlank() }?.lines()?.first(),
                    allDay = allDay,
                )
            }

            companion object {
                fun of(e: CalendarEventView): Span = if (e.allDay) {
                    Span(e, true, LocalDate.parse(e.start).atStartOfDay(), LocalDate.parse(e.end).atStartOfDay())
                } else {
                    Span(e, false, LocalDateTime.parse(e.start, SHOWN), LocalDateTime.parse(e.end, SHOWN))
                }
            }
        }
    }
}

/** 달력 칸 하나. weekday 는 "sun"(일요일 · 공휴일) · "sat" · "" (글자색) */
data class DayCell(
    val day: Int,
    val anchor: String,
    val inMonth: Boolean,
    val today: Boolean,
    val weekday: String,
    val titles: List<String>,
    val more: Int,
    val count: Int,
    /** 공휴일 · 기념일 이름 (여럿이면 공휴일 먼저 하나만) */
    val holiday: String? = null,
    val publicHoliday: Boolean = false,
) {
    /** 누르면 그 날 목록으로 가는 칸 */
    val linked: Boolean get() = inMonth && (count > 0 || holiday != null)
}

/** 날짜 하나에 묶은 일정 ("12월 2일 수요일"). holidays 는 "기독탄신일" · "어버이날(기념일)" */
data class AgendaDay(
    val label: String,
    val anchor: String,
    val today: Boolean,
    val rows: List<AgendaRow>,
    val holidays: String? = null,
    val publicHoliday: Boolean = false,
)

/** 일정 한 줄: 제목 / "15:00–16:00" · 기간 · 장소 */
data class AgendaRow(
    val time: String,
    val title: String,
    val initial: String,
    /** "12/5–12/7 · 공주" 처럼 여러 날 기간 · 장소. 없으면 빈 글자 */
    val sub: String,
    val memo: String?,
    val allDay: Boolean,
)
