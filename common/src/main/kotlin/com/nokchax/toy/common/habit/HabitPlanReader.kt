package com.nokchax.toy.common.habit

import com.nokchax.toy.common.domain.habit.Habit
import com.nokchax.toy.common.domain.habit.HabitPauseRepository
import com.nokchax.toy.common.domain.habit.HabitRepository
import com.nokchax.toy.common.domain.habit.HabitScheduleRepository
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.singleSpaced
import org.springframework.stereotype.Component

/** 습관을 일정 · 쉰 기간과 함께 읽는다 */
@Component
class HabitPlanReader(
    private val habitRepository: HabitRepository,
    private val scheduleRepository: HabitScheduleRepository,
    private val pauseRepository: HabitPauseRepository,
) {
    fun find(chatId: Long, ref: String): HabitPlan = of(habit(chatId, ref))

    fun ofChat(chatId: Long): List<HabitPlan> = of(habitRepository.findAllByChatIdOrderById(chatId))

    fun withReminder(): List<HabitPlan> = of(habitRepository.findAll().filter { it.remindBeforeMinutes != null })

    fun of(habit: Habit): HabitPlan = of(listOf(habit)).single()

    /** [ref] 는 id(#12, 12) · 이름 · 이름 일부 */
    fun habit(chatId: Long, ref: String): Habit {
        val name = ref.singleSpaced().removePrefix("#")
        return byId(chatId, name.toLongOrNull())
            ?: habitRepository.findByChatIdAndName(chatId, name)
            ?: byPartOfName(chatId, name)
    }

    private fun of(habits: List<Habit>): List<HabitPlan> {
        if (habits.isEmpty()) return emptyList()
        val ids = habits.map { it.id }
        val schedules = scheduleRepository.findAllByHabitIdIn(ids).groupBy { it.habitId }
        val pauses = pauseRepository.findAllByHabitIdInOrderByPausedOn(ids).groupBy { it.habitId }
        return habits.map { HabitPlan(it, schedules[it.id].orEmpty(), pauses[it.id].orEmpty()) }
    }

    private fun byId(chatId: Long, id: Long?): Habit? {
        if (id == null) return null
        return habitRepository.findById(id).orElse(null)?.takeIf { it.chatId == chatId }
    }

    private fun byPartOfName(chatId: Long, part: String): Habit {
        val found = habitRepository.findAllByChatIdOrderById(chatId).filter { it.name.contains(part, ignoreCase = true) }
        if (found.isEmpty()) botError("없는 습관이다옹: $part")
        return found.singleOrNull() ?: botError("[$part] 이 든 습관이 여럿이다옹: ${found.joinToString { it.name }}")
    }
}
