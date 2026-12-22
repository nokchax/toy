package com.nokchax.toy.web.web

import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.habit.HabitScheduleText
import com.nokchax.toy.common.habit.HabitView
import com.nokchax.toy.common.habit.ScheduleSlot
import org.springframework.util.MultiValueMap
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeParseException

data class HabitForm(
    val id: Long?,
    val name: String,
    val mode: HabitFormMode,
    val days: Set<String>,
    val time: String,
    val times: Map<String, String>,
    val reminder: String,
) {
    fun slots(): List<ScheduleSlot> = mode.slots(this)

    fun reminderMinutes(): Int? {
        if (reminder == ReminderOption.NONE) return null
        return reminder.toIntOrNull() ?: 0
    }

    companion object {
        fun empty() = HabitForm(null, "", HabitFormMode.SAME, emptySet(), "", emptyMap(), ReminderOption.ON_TIME)

        fun of(habit: HabitView): HabitForm {
            val sameTime = habit.times.values.distinct().singleOrNull()
            return HabitForm(
                id = habit.id,
                name = habit.name,
                mode = if (sameTime != null) HabitFormMode.SAME else HabitFormMode.EACH,
                days = if (habit.daily) emptySet() else habit.times.keys,
                time = sameTime.orEmpty(),
                times = habit.times,
                reminder = habit.remindBeforeMinutes?.toString() ?: ReminderOption.NONE,
            )
        }

        fun from(id: Long?, params: MultiValueMap<String, String>) = HabitForm(
            id = id,
            name = params.getFirst("name").orEmpty().trim(),
            mode = HabitFormMode.from(params.getFirst("mode")),
            days = params["days"].orEmpty().filter { it in DAY_NAMES }.toSet(),
            time = params.getFirst("time").orEmpty(),
            times = DAY_NAMES.associateWith { params.getFirst("time_$it").orEmpty() },
            reminder = params.getFirst("reminder")?.takeIf { ReminderOption.isValid(it) } ?: ReminderOption.ON_TIME,
        )

        private val DAY_NAMES = DayOfWeek.entries.map { it.name }
    }
}

/** [key] 는 폼이 보내는 mode 값 */
enum class HabitFormMode(val key: String, val slots: (HabitForm) -> List<ScheduleSlot>) {
    SAME("same", ::sameTimeSlots),
    EACH("each", ::eachDaySlots),
    ;

    companion object {
        fun from(key: String?): HabitFormMode = entries.firstOrNull { it.key == key } ?: SAME
    }
}

private fun sameTimeSlots(form: HabitForm): List<ScheduleSlot> {
    val chosen = form.days.map { DayOfWeek.valueOf(it) }.toSet().ifEmpty { DayOfWeek.entries.toSet() }
    if (form.time.isBlank()) botError("시각을 넣어 주세요")
    return listOf(ScheduleSlot(chosen, parseTime(form.time)))
}

private fun eachDaySlots(form: HabitForm): List<ScheduleSlot> {
    val filled = DayOfWeek.entries.filter { !form.times[it.name].isNullOrBlank() }
    if (filled.isEmpty()) botError("요일마다 시각을 하나 이상 넣어 주세요")
    return filled.groupBy { parseTime(form.times.getValue(it.name)) }
        .map { (time, days) -> ScheduleSlot(days.toSet(), time) }
}

private fun parseTime(text: String): LocalTime = try {
    LocalTime.parse(text.trim())
} catch (_: DateTimeParseException) {
    botError("시각은 HH:mm 으로 넣어 주세요: $text")
}

data class DayOption(val key: String, val label: String) {
    companion object {
        val ALL = DayOfWeek.entries.map { DayOption(it.name, HabitScheduleText.dayName(it)) }
    }
}

data class ReminderOption(val value: String, val label: String) {
    companion object {
        const val ON_TIME = "0"
        const val NONE = "none"

        /** 지금 값이 기본 목록에 없으면 끝에 더한다 */
        fun options(current: String): List<ReminderOption> = (BASE + current).distinct().map { ReminderOption(it, label(it)) }

        fun isValid(value: String): Boolean = value == NONE || value.toIntOrNull() != null

        private fun label(value: String) = if (value == NONE) "알림 없음" else HabitScheduleText.reminderText(value.toInt())

        private val BASE = listOf(ON_TIME, "5", "10", "30", "60", NONE)
    }
}
