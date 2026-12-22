package com.nokchax.toy.bot.habit

import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.habit.HabitScheduleText
import com.nokchax.toy.common.habit.HabitService
import com.nokchax.toy.common.habit.HabitView
import com.nokchax.toy.common.habit.ReminderSetting
import com.nokchax.toy.common.habit.ScheduleSlot

private const val REMINDER = "알림"

/** `<이름> <일정> [알림 <언제>]`. 이름은 일정이나 알림이 시작하기 전까지다 */
data class NewHabitArgs(val name: String, val schedule: List<ScheduleSlot>, val reminderMinutes: Int?) {
    companion object {
        fun parse(args: List<String>, usage: String): NewHabitArgs {
            if (args.isEmpty()) botError(usage)
            val nameLength = args.indices.drop(1).firstOrNull { HabitScheduleText.startsSchedule(args[it]) || args[it].startsWith(REMINDER) } ?: 1
            val rest = args.drop(nameLength)
            val scheduleLength = rest.indexOfFirst { it.startsWith(REMINDER) }.takeIf { it >= 0 } ?: rest.size
            val reminderMinutes = reminderMinutes(rest.drop(scheduleLength), usage)
            val schedule = rest.take(scheduleLength).joinToString(" ").ifBlank { botError(usage) }
            return NewHabitArgs(args.take(nameLength).joinToString(" "), HabitScheduleText.parse(schedule), reminderMinutes)
        }

        private fun reminderMinutes(args: List<String>, usage: String): Int? {
            if (args.isEmpty()) return ON_TIME
            val text = args.joinToString(" ").removePrefix(REMINDER).ifBlank { botError(usage) }
            return HabitScheduleText.reminder(text)
        }

        private const val ON_TIME = 0
    }
}

/** 습관에서 바꿀 수 있는 것 */
enum class HabitField(private val keywords: Set<String>, private val change: HabitService.(chatId: Long, habit: String, value: String) -> HabitView) {
    SCHEDULE(setOf("일정", "시간", "schedule"), { chatId, habit, value -> update(chatId, habit, null, HabitScheduleText.parse(value), null) }),
    REMINDER(setOf("알림", "reminder"), { chatId, habit, value -> update(chatId, habit, null, null, ReminderSetting(HabitScheduleText.reminder(value))) }),
    NAME(setOf("이름", "name"), { chatId, habit, value -> update(chatId, habit, value, null, null) }),
    ;

    fun update(habitService: HabitService, chatId: Long, habit: String, value: String): HabitView = habitService.change(chatId, habit, value)

    companion object {
        fun from(keyword: String): HabitField? = entries.firstOrNull { keyword in it.keywords }
    }
}
