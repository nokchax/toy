package com.nokchax.toy.common.habit

import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.daysUntil
import com.nokchax.toy.common.function.monday
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** 오늘 할 습관과 날마다 기록 */
@Service
class HabitQueryService(
    private val plans: HabitPlanReader,
    private val checks: HabitCheckStore,
) {
    @Transactional(readOnly = true)
    fun today(chatId: Long, today: LocalDate): TodayHabits {
        val habits = plans.ofChat(chatId)
        val checksByDay = checks.between(habits, today.monday(), today)
        val due = habits.mapNotNull { plan ->
            val time = plan.dueTime(today) ?: return@mapNotNull null
            val check = checksByDay[plan.habit.id to today]
            TodayHabit(plan.toView(), time, HabitDayStatus.of(check, today, today), check?.comment)
        }
        val fillable = habits.flatMap { plan ->
            plan.fillableDays(today) { checksByDay[plan.habit.id to it]?.closed == true }.map { FillableDay(plan.habit.id, plan.habit.name, it) }
        }
        return TodayHabits(today, due.sortedBy { it.time }, fillable)
    }

    @Transactional(readOnly = true)
    fun history(chatId: Long, ref: String, from: LocalDate, to: LocalDate, today: LocalDate): HabitHistory {
        if (to.isBefore(from)) botError("끝 날짜($to)가 시작 날짜($from)보다 앞이다옹")
        if (ChronoUnit.DAYS.between(from, to) > MAX_HISTORY_DAYS) botError("기록은 한 번에 ${MAX_HISTORY_DAYS}일까지 볼 수 있다옹")
        return history(plans.find(chatId, ref), from, to, today)
    }

    @Transactional(readOnly = true)
    fun histories(chatId: Long, from: LocalDate, to: LocalDate, today: LocalDate): List<HabitHistory> = plans.ofChat(chatId).map { history(it, from, to, today) }

    /** 연속은 [from] 전 기록까지 보고 센다 */
    private fun history(plan: HabitPlan, from: LocalDate, to: LocalDate, today: LocalDate): HabitHistory {
        val start = minOf(from, plan.habit.startsOn)
        val checksByDay = checks.between(listOf(plan), start, to)
        val days = start.daysUntil(to).map { date ->
            val check = checksByDay[plan.habit.id to date]
            HabitDay(date, plan.dayStatus(check, date, today), check?.doneOn, check?.doneAt, check?.comment)
        }
        return HabitHistory.of(plan.toView(), shown = days.filter { !it.date.isBefore(from) }, past = days.filter { !it.date.isAfter(today) })
    }

    companion object {
        const val MAX_HISTORY_DAYS = 400L
    }
}
