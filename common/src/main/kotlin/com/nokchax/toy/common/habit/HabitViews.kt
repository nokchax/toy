package com.nokchax.toy.common.habit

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
)

data class Reminder(val habitId: Long, val chatId: Long, val name: String, val dueOn: LocalDate, val time: LocalTime)
