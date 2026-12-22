package com.nokchax.toy.web.web

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.function.monday
import com.nokchax.toy.common.function.today
import com.nokchax.toy.common.habit.HabitQueryService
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

@Controller
class HabitPageController(
    private val habitService: HabitService,
    private val habitQueryService: HabitQueryService,
    private val calendarEvents: CalendarEvents,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @GetMapping("/habits")
    fun habits(model: Model): String {
        calendarEvents.prefetch()
        val today = clock.today()
        val from = today.monday().minusWeeks(WEEKS - 1)
        val to = from.plusWeeks(WEEKS).minusDays(1)
        val cards = habitQueryService.histories(chatId, from, to, today).map { HabitCard.of(it, today) }
        model.addAttribute("cards", cards)
        model.addAttribute("doneToday", cards.count { it.doneToday })
        model.addAttribute("dueToday", cards.count { it.dueToday })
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
            habitService.add(chatId, form.name, form.slots(), form.reminderMinutes(), clock.today())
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
        model.addAttribute("days", DayOption.ALL)
        model.addAttribute("reminders", ReminderOption.options(form.reminder))
        return "habit-form"
    }

    companion object {
        private const val WEEKS = 53L
    }
}
