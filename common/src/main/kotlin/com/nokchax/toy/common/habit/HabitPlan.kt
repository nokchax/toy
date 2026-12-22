package com.nokchax.toy.common.habit

import com.nokchax.toy.common.domain.habit.Habit
import com.nokchax.toy.common.domain.habit.HabitCheck
import com.nokchax.toy.common.domain.habit.HabitPause
import com.nokchax.toy.common.domain.habit.HabitSchedule
import com.nokchax.toy.common.function.daysUntil
import com.nokchax.toy.common.function.monday
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/** 습관과 그 일정 · 쉰 기간. 언제 해야 하는 습관인지 안다 */
class HabitPlan(val habit: Habit, val schedule: List<HabitSchedule>, val pauses: List<HabitPause>) {
    val daily: Boolean get() = schedule.size == DayOfWeek.entries.size

    val openPause: HabitPause? get() = pauses.firstOrNull { it.open }

    fun paused(date: LocalDate): Boolean = pauses.any { it.covers(date) }

    /** 그 날 해야 하는 시각. 해야 하는 날이 아니거나 쉬는 중이면 null */
    fun dueTime(date: LocalDate): LocalTime? = scheduledTime(date)?.takeIf { !paused(date) }

    fun dayStatus(check: HabitCheck?, date: LocalDate, today: LocalDate): HabitDayStatus = when {
        scheduledTime(date) == null -> HabitDayStatus.OFF
        check?.closed != true && paused(date) -> HabitDayStatus.PAUSED
        else -> HabitDayStatus.of(check, date, today)
    }

    /** [today] 에 하면 채울 수 있는, 이번 주에 놓친 날. 매일 하는 습관은 채우지 않는다 */
    fun fillableDays(today: LocalDate, closed: (LocalDate) -> Boolean): List<LocalDate> {
        if (daily) return emptyList()
        return today.monday().daysUntil(today.minusDays(1)).filter { dueTime(it) != null && !closed(it) }
    }

    fun toView(): HabitView {
        val times = timesByDay()
        return HabitView(
            id = habit.id,
            name = habit.name,
            schedule = HabitScheduleText.format(times),
            times = times.entries.associate { (day, time) -> day.name to time.toString() },
            daily = daily,
            remindBeforeMinutes = habit.remindBeforeMinutes,
            reminder = HabitScheduleText.reminderText(habit.remindBeforeMinutes),
            startsOn = habit.startsOn,
            pausedOn = openPause?.pausedOn,
        )
    }

    private fun scheduledTime(date: LocalDate): LocalTime? = schedule.firstOrNull { it.day == date.dayOfWeek }?.time?.takeIf { habit.started(date) }

    private fun timesByDay(): Map<DayOfWeek, LocalTime> = schedule.sortedBy { it.dayOfWeek }.associate { it.day to it.time }
}

/** 로그에 쓰는 이름 */
internal fun Habit.label(): String = "#$id $name"
