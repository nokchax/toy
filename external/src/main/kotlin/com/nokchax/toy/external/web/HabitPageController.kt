package com.nokchax.toy.external.web

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.habit.HabitDay
import com.nokchax.toy.common.habit.HabitDayStatus
import com.nokchax.toy.common.habit.HabitHistory
import com.nokchax.toy.common.habit.HabitScheduleText
import com.nokchax.toy.common.habit.HabitService
import com.nokchax.toy.common.habit.HabitView
import com.nokchax.toy.common.habit.ReminderSetting
import com.nokchax.toy.common.habit.ScheduleSlot
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.util.MultiValueMap
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.servlet.mvc.support.RedirectAttributes
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * 습관 화면: 습관마다 최근 26주 잔디 (깃헙처럼 한 칸이 하루, 세로가 월 ~ 일) 와 달성률 · 연속, 등록 · 수정 · 삭제 폼.
 * 웹에서 처음 생긴 쓰기 화면이다 (CSRF 토큰은 Thymeleaf 폼이 넣는다). 저장한 뒤에는 목록으로 돌아간다.
 */
@Controller
class HabitPageController(
    private val habitService: HabitService,
    private val calendarEvents: CalendarEvents,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @GetMapping("/habits")
    fun habits(model: Model): String {
        calendarEvents.prefetch()
        val today = LocalDate.now(clock)
        val from = HabitService.monday(today).minusWeeks(WEEKS - 1)
        val to = from.plusWeeks(WEEKS).minusDays(1)
        val cards = habitService.histories(chatId, from, to, today).map { HabitCard.of(it, today) }
        model.addAttribute("cards", cards)
        model.addAttribute("doneToday", cards.count { it.today == HabitDayStatus.DONE || it.today == HabitDayStatus.MADE_UP })
        model.addAttribute("dueToday", cards.count { it.today != null && it.today != HabitDayStatus.OFF })
        return "habits"
    }

    @GetMapping("/habits/new")
    fun newHabit(model: Model): String = form(model, HabitForm.empty())

    @GetMapping("/habits/{id}/edit")
    fun edit(@PathVariable id: Long, model: Model): String = form(model, HabitForm.of(habitService.get(chatId, id.toString())))

    @PostMapping("/habits")
    fun create(@RequestParam params: MultiValueMap<String, String>, model: Model, redirect: RedirectAttributes): String {
        val form = HabitForm.from(null, params)
        return save(form, model, redirect) {
            habitService.add(chatId, form.name, form.slots(), form.reminderMinutes(), LocalDate.now(clock))
        }
    }

    @PostMapping("/habits/{id}")
    fun update(@PathVariable id: Long, @RequestParam params: MultiValueMap<String, String>, model: Model, redirect: RedirectAttributes): String {
        val form = HabitForm.from(id, params)
        return save(form, model, redirect) {
            habitService.update(chatId, id.toString(), form.name, form.slots(), ReminderSetting(form.reminderMinutes()))
        }
    }

    @PostMapping("/habits/{id}/delete")
    fun delete(@PathVariable id: Long, redirect: RedirectAttributes): String {
        val habit = habitService.delete(chatId, id.toString())
        redirect.addFlashAttribute("notice", "${habit.name} 습관을 지웠어요")
        return "redirect:/habits"
    }

    /** 저장에 실패하면 (이름 겹침 · 일정 없음 등) 입력한 그대로 폼을 다시 보여 준다 */
    private fun save(form: HabitForm, model: Model, redirect: RedirectAttributes, block: () -> HabitView): String = try {
        val habit = block()
        redirect.addFlashAttribute("notice", "${habit.name} 저장했어요 · ${habit.schedule} · ${habit.reminder}")
        "redirect:/habits"
    } catch (e: BotException) {
        model.addAttribute("error", e.message)
        form(model, form)
    }

    private fun form(model: Model, form: HabitForm): String {
        model.addAttribute("form", form)
        model.addAttribute("days", DAYS)
        model.addAttribute("reminders", ReminderOption.options(form.reminder))
        return "habit-form"
    }

    companion object {
        /** 1년 치. 화면에는 폭만큼 최근 주가 보이고 (가로 스크롤 없음), 달성률 · 최장 연속은 이 기간으로 센다 */
        const val WEEKS = 53L
        val DAYS = DayOfWeek.entries.map { DayOption(it.name, HabitScheduleText.dayName(it)) }
    }
}

data class DayOption(val key: String, val label: String)

data class ReminderOption(val value: String, val label: String) {
    companion object {
        private val BASE = listOf("0", "5", "10", "30", "60", "none")

        /** 기본 선택지 + 지금 값이 그 밖이면 (봇에서 90분 전으로 정함 등) 그것도 */
        fun options(current: String): List<ReminderOption> = (BASE + listOf(current).filter { it !in BASE })
            .map { ReminderOption(it, if (it == "none") "알림 없음" else HabitScheduleText.reminderText(it.toInt())) }
    }
}

/**
 * 등록 · 수정 폼 값. mode same: 고른 요일(안 고르면 매일)에 같은 시각, each: 요일마다 시각 (빈 요일은 안 함).
 * reminder: 분 수 글자 또는 "none"
 */
data class HabitForm(
    val id: Long?,
    val name: String,
    val mode: String,
    val days: Set<String>,
    val time: String,
    val times: Map<String, String>,
    val reminder: String,
) {
    fun slots(): List<ScheduleSlot> = if (mode == "each") {
        val byDay = DayOfWeek.entries.mapNotNull { day -> times[day.name]?.takeIf { it.isNotBlank() }?.let { day to time(it) } }
        if (byDay.isEmpty()) botError("요일마다 시각을 하나 이상 넣어 주세요")
        byDay.groupBy({ it.second }, { it.first }).map { (time, days) -> ScheduleSlot(days.toSet(), time) }
    } else {
        val chosen = days.map { DayOfWeek.valueOf(it) }.toSet().ifEmpty { DayOfWeek.entries.toSet() }
        listOf(ScheduleSlot(chosen, time(time.ifBlank { botError("시각을 넣어 주세요") })))
    }

    fun reminderMinutes(): Int? = if (reminder == "none") null else reminder.toIntOrNull() ?: 0

    private fun time(text: String): LocalTime = try {
        LocalTime.parse(text.trim())
    } catch (_: DateTimeParseException) {
        botError("시각은 HH:mm 으로 넣어 주세요: $text")
    }

    companion object {
        fun empty() = HabitForm(null, "", "same", emptySet(), "", emptyMap(), "0")

        fun of(h: HabitView): HabitForm {
            val distinct = h.times.values.toSet()
            val same = distinct.size == 1
            return HabitForm(
                id = h.id,
                name = h.name,
                mode = if (same) "same" else "each",
                days = if (h.daily) emptySet() else h.times.keys,
                time = if (same) distinct.single() else "",
                times = h.times,
                reminder = h.remindBeforeMinutes?.toString() ?: "none",
            )
        }

        fun from(id: Long?, params: MultiValueMap<String, String>) = HabitForm(
            id = id,
            name = params.getFirst("name").orEmpty().trim(),
            mode = if (params.getFirst("mode") == "each") "each" else "same",
            days = params["days"].orEmpty().filter { d -> DayOfWeek.entries.any { it.name == d } }.toSet(),
            time = params.getFirst("time").orEmpty(),
            times = DayOfWeek.entries.associate { it.name to params.getFirst("time_${it.name}").orEmpty() },
            reminder = params.getFirst("reminder")?.takeIf { it == "none" || it.toIntOrNull() != null } ?: "0",
        )
    }
}

/** 습관 하나의 카드: 이름 · 일정 · 알림 · 달성률 · 연속, 잔디 (주마다 한 열) */
data class HabitCard(
    val id: Long,
    val name: String,
    val schedule: String,
    val reminder: String,
    val rate: String,
    val streak: Int,
    val bestStreak: Int,
    /** 오늘 상태. 오늘 할 날이 아니면 OFF */
    val today: HabitDayStatus?,
    val todayText: String,
    val weeks: List<List<GrassCell>>,
    /** 열마다 위에 쓸 달 ("12월"), 달이 바뀌는 주에만 */
    val monthLabels: List<String>,
) {
    companion object {
        private val TIME = DateTimeFormatter.ofPattern("HH:mm")

        fun of(h: HabitHistory, today: LocalDate): HabitCard {
            val todayStatus = h.days.firstOrNull { it.date == today }?.status
            var lastMonth = 0
            val weeks = h.days.chunked(7)
            return HabitCard(
                id = h.habit.id,
                name = h.habit.name,
                schedule = h.habit.schedule,
                reminder = h.habit.reminder,
                rate = h.rate?.let { "$it%" } ?: "–",
                streak = h.streak,
                bestStreak = h.bestStreak,
                today = todayStatus,
                todayText = when (todayStatus) {
                    HabitDayStatus.DONE, HabitDayStatus.MADE_UP -> "오늘 완료"
                    HabitDayStatus.SKIPPED -> "오늘은 쉼"
                    HabitDayStatus.PENDING -> "오늘 할 차례"
                    else -> "오늘은 쉬는 날"
                },
                weeks = weeks.map { week -> week.map { GrassCell.of(it) } },
                monthLabels = weeks.map { week ->
                    val month = week.first().date.monthValue
                    if (month != lastMonth) {
                        lastMonth = month
                        "${month}월"
                    } else {
                        ""
                    }
                },
            )
        }

        fun info(d: HabitDay): String {
            val date = "${d.date.monthValue}/${d.date.dayOfMonth}(${HabitScheduleText.dayName(d.date.dayOfWeek)})"
            val state = when (d.status) {
                HabitDayStatus.DONE -> "완료${d.doneAt?.let { " ${it.format(TIME)}" } ?: ""}"
                HabitDayStatus.MADE_UP -> "${d.doneOn?.let { "${it.monthValue}/${it.dayOfMonth}" }} 에 채움"
                HabitDayStatus.SKIPPED -> "쉼"
                HabitDayStatus.MISSED -> "못함"
                HabitDayStatus.PENDING -> "오늘, 아직"
                HabitDayStatus.UPCOMING -> "앞으로"
                HabitDayStatus.OFF -> "하는 날 아님"
            }
            return listOfNotNull(date, state, d.comment).joinToString(" · ")
        }
    }
}

/** 잔디 한 칸: css 는 g-done · g-made · g-skip · g-miss · g-today · g-next · g-off */
data class GrassCell(val css: String, val info: String) {
    companion object {
        fun of(d: HabitDay) = GrassCell(
            when (d.status) {
                HabitDayStatus.DONE -> "g-done"
                HabitDayStatus.MADE_UP -> "g-made"
                HabitDayStatus.SKIPPED -> "g-skip"
                HabitDayStatus.MISSED -> "g-miss"
                HabitDayStatus.PENDING -> "g-today"
                HabitDayStatus.UPCOMING -> "g-next"
                HabitDayStatus.OFF -> "g-off"
            },
            HabitCard.info(d),
        )
    }
}
