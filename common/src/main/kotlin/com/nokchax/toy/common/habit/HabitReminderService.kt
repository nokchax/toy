package com.nokchax.toy.common.habit

import com.nokchax.toy.common.domain.habit.HabitCheck
import com.nokchax.toy.common.domain.habit.HabitRecap
import com.nokchax.toy.common.domain.habit.HabitRecapRepository
import com.nokchax.toy.common.domain.habit.HabitRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime

/** 할 시각 알림과 저녁 정리 */
@Service
class HabitReminderService(
    private val plans: HabitPlanReader,
    private val checks: HabitCheckStore,
    private val queryService: HabitQueryService,
    private val habitRepository: HabitRepository,
    private val recapRepository: HabitRecapRepository,
) {
    @Transactional(readOnly = true)
    fun dueReminders(now: ZonedDateTime): List<Reminder> {
        val today = now.toLocalDate()
        // 하루 전까지 알릴 수 있어서 내일 몫도, 자정 직전 몫이 늦을 수 있어서 어제 몫도 본다
        val days = listOf(today.minusDays(1), today, today.plusDays(1))
        val habits = plans.withReminder()
        val checksByDay = checks.between(habits, days.first(), days.last())
        return habits.flatMap { plan ->
            days.filter { needsReminder(checksByDay[plan.habit.id to it]) }.mapNotNull { dueReminder(plan, it, now.toLocalDateTime()) }
        }
    }

    @Transactional
    fun reminded(habitId: Long, dueOn: LocalDate, messageId: Int, now: ZonedDateTime): Long {
        val check = checks.findOrCreate(habitId, dueOn)
        check.reminded(now, messageId)
        return check.id
    }

    @Transactional
    fun checkIdOf(habitId: Long, dueOn: LocalDate): Long = checks.findOrCreate(habitId, dueOn).id

    @Transactional(readOnly = true)
    fun recapChats(now: ZonedDateTime, recapTime: LocalTime): List<Long> {
        if (now.toLocalTime().isBefore(recapTime)) return emptyList()
        return habitRepository.findChatIds().filter { !recapRepository.existsByChatIdAndRecapOn(it, now.toLocalDate()) }
    }

    /** 할 시각이 지났는데 아직 안 한 습관과 이번 주에 채울 수 있는 날 */
    @Transactional(readOnly = true)
    fun recap(chatId: Long, now: ZonedDateTime): TodayHabits {
        val today = queryService.today(chatId, now.toLocalDate())
        return today.copy(due = today.due.filter { it.status == HabitDayStatus.PENDING && !it.time.isAfter(now.toLocalTime()) })
    }

    @Transactional
    fun recapped(chatId: Long, on: LocalDate) {
        if (!recapRepository.existsByChatIdAndRecapOn(chatId, on)) recapRepository.save(HabitRecap(chatId, on))
    }

    private fun needsReminder(check: HabitCheck?): Boolean = check == null || (!check.closed && check.remindedAt == null)

    private fun dueReminder(plan: HabitPlan, date: LocalDate, now: LocalDateTime): Reminder? {
        val habit = plan.habit
        val time = plan.dueTime(date) ?: return null
        val remindAt = date.atTime(time).minusMinutes(habit.remindBeforeMinutes!!.toLong())
        val dueNow = !remindAt.isAfter(now) && now.isBefore(remindAt.plus(LATE_LIMIT))
        return if (dueNow) Reminder(habit.id, habit.chatId, habit.name, date, time) else null
    }

    companion object {
        /** bot 이 꺼져 있었으면 이만큼 늦은 알림까지만 보낸다 */
        val LATE_LIMIT: Duration = Duration.ofHours(2)
    }
}
