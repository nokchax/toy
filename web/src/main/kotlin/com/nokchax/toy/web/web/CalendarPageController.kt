package com.nokchax.toy.web.web

import com.nokchax.toy.common.calendar.CalendarEventView
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.function.toKoreanText
import com.nokchax.toy.common.function.toYearMonthOrNull
import com.nokchax.toy.common.function.today
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import java.time.Clock
import java.time.YearMonth

private val log = KotlinLogging.logger {}

@Controller
class CalendarPageController(
    private val calendarEvents: CalendarEvents,
    private val clock: Clock,
) {
    @GetMapping("/calendar")
    fun calendar(@RequestParam(required = false) month: String?, model: Model): String {
        val today = clock.today()
        val current = YearMonth.from(today)
        val selected = month?.toYearMonthOrNull() ?: current
        val events = eventsOrError(selected, model)

        model.addAttribute("title", selected.toKoreanText())
        model.addAttribute("prevMonth", selected.minusMonths(1).toString())
        model.addAttribute("nextMonth", selected.plusMonths(1).toString())
        model.addAttribute("thisMonth", current.takeIf { it != selected }?.toString())
        model.addAttribute("page", CalendarMonth.of(selected, events, today))
        return "calendar"
    }

    /** 일정을 못 받아도 빈 달력은 보인다 */
    private fun eventsOrError(month: YearMonth, model: Model): List<CalendarEventView> = try {
        calendarEvents.of(month)
    } catch (e: BotException) {
        model.addAttribute("error", e.message)
        emptyList()
    } catch (e: RuntimeException) {
        log.warn(e) { "calendar page: failed to load events" }
        model.addAttribute("error", "일정을 불러오지 못했어요. 잠시 뒤 다시 열어 주세요.")
        emptyList()
    }
}
