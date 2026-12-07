package com.nokchax.toy.common.habit

import com.nokchax.toy.common.domain.habit.HabitCheckStatus
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/** 알림 설정을 바꿀 때: minutes null = 알리지 않음, 0 = 제시간 */
data class ReminderSetting(val minutes: Int?)

data class HabitView(
    val id: Long,
    val name: String,
    /** "월수금 19:00 · 토 10:00" */
    val schedule: String,
    /** 요일(MONDAY ...) → "19:00" */
    val times: Map<String, String>,
    val daily: Boolean,
    val remindBeforeMinutes: Int?,
    /** "제시간 알림" · "10분 전 알림" · "알림 없음" */
    val reminder: String,
    val startsOn: LocalDate,
)

enum class HabitDayStatus(
    /** 한 날 (채운 날 포함) */
    val done: Boolean = false,
    /** 달성률에 셀 날 (한 날 + 못한 날) */
    val counted: Boolean = false,
) {
    /** 해야 하는 날 아님 (또는 시작 전) */
    OFF,
    DONE(done = true, counted = true),

    /** 그 주 다른 날에 채움 */
    MADE_UP(done = true, counted = true),
    SKIPPED,
    MISSED(counted = true),

    /** 오늘, 아직 */
    PENDING,
    UPCOMING,
}

data class TodayHabit(val habit: HabitView, val time: LocalTime, val status: HabitDayStatus, val comment: String?)

/** 이번 주에 놓쳐서 아직 채울 수 있는 날 */
data class FillableDay(val habitId: Long, val name: String, val dueOn: LocalDate)

data class TodayHabits(val date: LocalDate, val due: List<TodayHabit>, val fillable: List<FillableDay>) {
    val empty: Boolean get() = due.isEmpty() && fillable.isEmpty()
}

data class CheckResult(
    val checkId: Long,
    val habit: HabitView,
    val dueOn: LocalDate,
    val status: HabitCheckStatus,
    /** 실제로 한 날. dueOn 과 다르면 채운 것 */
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
    /** 기간 안에서 한 날 (채운 날 포함) */
    val done: Int,
    /** 기간 안에서 셀 날 (한 날 + 못한 날. 쉼 · 오늘 · 앞날은 빼고) */
    val counted: Int,
    /** 달성률 %. 셀 날이 없으면 null */
    val rate: Int?,
    /** 지금 연속 (쉼은 건너뛴다) */
    val streak: Int,
    val bestStreak: Int,
)

data class Reminder(val habitId: Long, val chatId: Long, val name: String, val dueOn: LocalDate, val time: LocalTime)
