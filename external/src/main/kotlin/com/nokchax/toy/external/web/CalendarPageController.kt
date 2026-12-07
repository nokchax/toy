package com.nokchax.toy.external.web

import com.nokchax.toy.common.exception.BotException
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth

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
