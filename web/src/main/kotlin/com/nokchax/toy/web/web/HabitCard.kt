package com.nokchax.toy.web.web

import com.nokchax.toy.common.function.toMonthDayText
import com.nokchax.toy.common.habit.HabitDay
import com.nokchax.toy.common.habit.HabitDayStatus
import com.nokchax.toy.common.habit.HabitHistory
import com.nokchax.toy.common.habit.HabitScheduleText
import java.time.LocalDate
import java.time.format.DateTimeFormatter

data class HabitCard(
    val id: Long,
    val name: String,
    val schedule: String,
    val reminder: String,
    val paused: String?,
    val rate: String,
    val streak: Int,
    val bestStreak: Int,
    val today: HabitDayStatus?,
    val todayText: String,
    val weeks: List<List<GrassCell>>,
    val monthLabels: List<String>,
) {
    val doneToday: Boolean get() = today?.done == true

    val dueToday: Boolean get() = today != null && today !in RESTING

    companion object {
        fun of(history: HabitHistory, today: LocalDate): HabitCard {
            val habit = history.habit
            val todayStatus = history.days.firstOrNull { it.date == today }?.status
            val weeks = history.days.chunked(DAYS_PER_WEEK)
            return HabitCard(
                id = habit.id,
                name = habit.name,
                schedule = habit.schedule,
                reminder = habit.reminder,
                paused = habit.pausedOn?.let { "${HabitScheduleText.date(it)} 부터 쉬는 중" },
                rate = history.rate?.let { "$it%" } ?: "–",
                streak = history.streak,
                bestStreak = history.bestStreak,
                today = todayStatus,
                todayText = if (habit.paused) "쉬는 중" else todayText(todayStatus),
                weeks = weeks.map { week -> week.map { GrassCell.of(it) } },
                monthLabels = monthLabels(weeks),
            )
        }

        private fun todayText(status: HabitDayStatus?): String = when (status) {
            HabitDayStatus.DONE, HabitDayStatus.MADE_UP -> "오늘 완료"
            HabitDayStatus.SKIPPED -> "오늘은 쉼"
            HabitDayStatus.PENDING -> "오늘 할 차례"
            else -> "오늘은 쉬는 날"
        }

        /** 앞 주와 달이 다른 주에만 달 이름을 단다 */
        private fun monthLabels(weeks: List<List<HabitDay>>): List<String> {
            val months = weeks.map { it.first().date.monthValue }
            return months.mapIndexed { index, month -> if (month == months.getOrNull(index - 1)) "" else "${month}월" }
        }

        private const val DAYS_PER_WEEK = 7
        private val RESTING = setOf(HabitDayStatus.OFF, HabitDayStatus.PAUSED)
    }
}

data class GrassCell(val css: String, val info: String) {
    companion object {
        fun of(day: HabitDay): GrassCell = when (day.status) {
            HabitDayStatus.DONE -> cell(day, "g-done", listOfNotNull("완료", day.doneAt?.format(TIME)).joinToString(" "))
            HabitDayStatus.MADE_UP -> cell(day, "g-made", "${day.doneOn?.toMonthDayText()} 에 채움")
            HabitDayStatus.SKIPPED -> cell(day, "g-skip", "쉼")
            HabitDayStatus.PAUSED -> cell(day, "g-pause", "쉬는 기간")
            HabitDayStatus.MISSED -> cell(day, "g-miss", "못함")
            HabitDayStatus.PENDING -> cell(day, "g-today", "오늘, 아직")
            HabitDayStatus.UPCOMING -> cell(day, "g-next", "앞으로")
            HabitDayStatus.OFF -> cell(day, "g-off", "하는 날 아님")
        }

        private fun cell(day: HabitDay, css: String, state: String) = GrassCell(css, listOfNotNull(HabitScheduleText.date(day.date), state, day.comment).joinToString(" · "))

        private val TIME = DateTimeFormatter.ofPattern("HH:mm")
    }
}
