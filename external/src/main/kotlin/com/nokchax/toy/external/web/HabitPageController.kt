package com.nokchax.toy.external.web

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.habit.HabitDayStatus
import com.nokchax.toy.common.habit.HabitScheduleText
import com.nokchax.toy.common.habit.HabitService
import com.nokchax.toy.common.habit.HabitView
import com.nokchax.toy.common.habit.ReminderSetting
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
