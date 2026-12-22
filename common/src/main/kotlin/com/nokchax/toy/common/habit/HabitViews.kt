package com.nokchax.toy.common.habit

import com.nokchax.toy.common.domain.habit.HabitCheck
import com.nokchax.toy.common.domain.habit.HabitCheckStatus
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

data class ReminderSetting(val minutes: Int?)

data class HabitView(
    val id: Long,
    val name: String,
    val schedule: String,
    val times: Map<String, String>,
    val daily: Boolean,
    val remindBeforeMinutes: Int?,
    val reminder: String,
    val startsOn: LocalDate,
    val pausedOn: LocalDate?,
) {
    val paused: Boolean get() = pausedOn != null
}

enum class HabitDayStatus(
    val done: Boolean = false,
    val counted: Boolean = false,
) {
    OFF,
    DONE(done = true, counted = true),
    MADE_UP(done = true, counted = true),
    SKIPPED,
    PAUSED,
    MISSED(counted = true),
    PENDING,
    UPCOMING,
    ;

    companion object {
        /** 해야 하는 날의 상태 */
        fun of(check: HabitCheck?, date: LocalDate, today: LocalDate): HabitDayStatus = when {
            check?.status == HabitCheckStatus.DONE -> if (check.doneOn?.isAfter(date) == true) MADE_UP else DONE
            check?.status == HabitCheckStatus.SKIPPED -> SKIPPED
            date.isBefore(today) -> MISSED
            date == today -> PENDING
            else -> UPCOMING
        }
    }
}

data class TodayHabit(val habit: HabitView, val time: LocalTime, val status: HabitDayStatus, val comment: String?)

data class FillableDay(val habitId: Long, val name: String, val dueOn: LocalDate)

data class TodayHabits(val date: LocalDate, val due: List<TodayHabit>, val fillable: List<FillableDay>) {
    val empty: Boolean get() = due.isEmpty() && fillable.isEmpty()
}

data class CheckResult(
    val checkId: Long,
    val habit: HabitView,
    val dueOn: LocalDate,
    val status: HabitCheckStatus,
    val doneOn: LocalDate?,
    val doneAt: ZonedDateTime?,
    val comment: String?,
) {
    val madeUp: Boolean get() = status == HabitCheckStatus.DONE && doneOn != null && doneOn.isAfter(dueOn)

    companion object {
        fun of(plan: HabitPlan, check: HabitCheck) = CheckResult(
            checkId = check.id,
            habit = plan.toView(),
            dueOn = check.dueOn,
            status = check.status,
            doneOn = check.doneOn,
            doneAt = check.doneAt,
            comment = check.comment,
        )
    }
}

data class HabitDay(val date: LocalDate, val status: HabitDayStatus, val doneOn: LocalDate?, val doneAt: ZonedDateTime?, val comment: String?)

data class HabitHistory(
    val habit: HabitView,
    val days: List<HabitDay>,
    val done: Int,
    val counted: Int,
    val rate: Int?,
    val streak: Int,
    val bestStreak: Int,
) {
    companion object {
        /** 달성률은 보여 주는 [shown] 로, 연속은 처음부터 오늘까지 [past] 로 센다 */
        fun of(habit: HabitView, shown: List<HabitDay>, past: List<HabitDay>): HabitHistory {
            val counted = shown.filter { it.status.counted }
            val done = counted.count { it.status.done }
            val streaks = streaks(past)
            return HabitHistory(
                habit = habit,
                days = shown,
                done = done,
                counted = counted.size,
                rate = if (counted.isEmpty()) null else done * 100 / counted.size,
                streak = streaks.last(),
                bestStreak = streaks.max(),
            )
        }

        /** 날마다 그때까지의 연속. 못한 날에만 끊기고, 쉬었거나 할 날이 아니면 그대로다 */
        private fun streaks(days: List<HabitDay>): List<Int> = days.runningFold(0) { streak, day ->
            when {
                day.status.done -> streak + 1
                day.status == HabitDayStatus.MISSED -> 0
                else -> streak
            }
        }
    }
}

data class Reminder(val habitId: Long, val chatId: Long, val name: String, val dueOn: LocalDate, val time: LocalTime)
