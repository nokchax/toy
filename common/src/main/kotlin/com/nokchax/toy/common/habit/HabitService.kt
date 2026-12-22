package com.nokchax.toy.common.habit

import com.nokchax.toy.common.domain.habit.Habit
import com.nokchax.toy.common.domain.habit.HabitCheckRepository
import com.nokchax.toy.common.domain.habit.HabitPause
import com.nokchax.toy.common.domain.habit.HabitPauseRepository
import com.nokchax.toy.common.domain.habit.HabitRepository
import com.nokchax.toy.common.domain.habit.HabitSchedule
import com.nokchax.toy.common.domain.habit.HabitScheduleRepository
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.singleSpaced
import com.nokchax.toy.common.habit.HabitScheduleText.date
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate

/** 습관 등록 · 바꾸기 · 지우기 · 쉬기 */
@Service
class HabitService(
    private val plans: HabitPlanReader,
    private val habitRepository: HabitRepository,
    private val scheduleRepository: HabitScheduleRepository,
    private val checkRepository: HabitCheckRepository,
    private val pauseRepository: HabitPauseRepository,
) {
    private val log = KotlinLogging.logger {}

    @Transactional(readOnly = true)
    fun list(chatId: Long): List<HabitView> = plans.ofChat(chatId).map { it.toView() }

    @Transactional(readOnly = true)
    fun get(chatId: Long, ref: String): HabitView = plans.find(chatId, ref).toView()

    @Transactional
    fun add(chatId: Long, name: String, schedule: List<ScheduleSlot>, remindBeforeMinutes: Int?, today: LocalDate): HabitView {
        val validName = validName(name)
        checkUnused(chatId, validName)
        validateReminder(remindBeforeMinutes)
        val habit = habitRepository.save(Habit(chatId, validName, remindBeforeMinutes, today))
        val added = HabitPlan(habit, saveSchedule(habit.id, schedule), emptyList()).toView()
        log.info { "습관 등록 ${habit.label()} (${added.schedule}, ${added.reminder})" }
        return added
    }

    /** 넘긴 것만 바꾼다 */
    @Transactional
    fun update(chatId: Long, ref: String, name: String?, schedule: List<ScheduleSlot>?, reminder: ReminderSetting?): HabitView {
        val plan = plans.find(chatId, ref)
        val habit = plan.habit
        name?.let { rename(habit, it) }
        reminder?.let { changeReminder(habit, it) }
        val schedules = schedule?.let { replaceSchedule(habit.id, it) } ?: plan.schedule
        log.info { "습관 수정 ${habit.label()}" }
        return HabitPlan(habit, schedules, plan.pauses).toView()
    }

    @Transactional
    fun delete(chatId: Long, ref: String): HabitView {
        val plan = plans.find(chatId, ref)
        val habit = plan.habit
        checkRepository.deleteAllByHabitId(habit.id)
        scheduleRepository.deleteAllByHabitId(habit.id)
        pauseRepository.deleteAllByHabitId(habit.id)
        habitRepository.delete(habit)
        log.info { "습관 삭제 ${habit.label()}" }
        return plan.toView()
    }

    @Transactional
    fun pause(chatId: Long, ref: String, from: LocalDate, today: LocalDate): HabitView {
        val plan = plans.find(chatId, ref)
        val habit = plan.habit
        validatePause(plan, from, today)
        val pause = pauseRepository.save(HabitPause(habit.id, from))
        log.info { "습관 쉬기 ${habit.label()} $from 부터" }
        return HabitPlan(habit, plan.schedule, plan.pauses + pause).toView()
    }

    @Transactional
    fun resume(chatId: Long, ref: String, today: LocalDate): HabitView {
        val plan = plans.find(chatId, ref)
        val habit = plan.habit
        val pause = plan.openPause ?: botError("${habit.name} 은 쉬는 중이 아니다옹")
        val pauses = endPause(plan, pause, today)
        log.info { "습관 다시 시작 ${habit.label()} $today (${pause.pausedOn} 부터 쉼)" }
        return HabitPlan(habit, plan.schedule, pauses).toView()
    }

    private fun rename(habit: Habit, name: String) {
        val newName = validName(name)
        if (newName == habit.name) return
        checkUnused(habit.chatId, newName)
        habit.rename(newName)
    }

    private fun changeReminder(habit: Habit, reminder: ReminderSetting) {
        validateReminder(reminder.minutes)
        habit.changeReminder(reminder.minutes)
    }

    private fun replaceSchedule(habitId: Long, slots: List<ScheduleSlot>): List<HabitSchedule> {
        scheduleRepository.deleteAllByHabitId(habitId)
        return saveSchedule(habitId, slots)
    }

    private fun saveSchedule(habitId: Long, slots: List<ScheduleSlot>): List<HabitSchedule> {
        if (slots.isEmpty()) botError(HabitScheduleText.USAGE)
        val schedules = slots.flatMap { slot -> slot.days.map { HabitSchedule(habitId, it.value, slot.time) } }
        if (schedules.distinctBy { it.dayOfWeek }.size != schedules.size) botError("같은 요일이 두 번 들어갔다옹 (요일마다 시각 하나)")
        return scheduleRepository.saveAll(schedules)
    }

    /** 오늘 쉬기 시작했으면 쉰 기록 없이 되돌린다. 끝낸 뒤의 쉰 기간을 돌려준다 */
    private fun endPause(plan: HabitPlan, pause: HabitPause, today: LocalDate): List<HabitPause> {
        if (pause.pausedOn.isBefore(today)) {
            pause.resume(today)
            return plan.pauses
        }
        pauseRepository.delete(pause)
        return plan.pauses - pause
    }

    private fun validatePause(plan: HabitPlan, from: LocalDate, today: LocalDate) {
        val name = plan.habit.name
        plan.openPause?.let { botError("$name 은 ${date(it.pausedOn)} 부터 쉬는 중이다옹") }
        if (from.isAfter(today)) botError("쉬기 시작하는 날은 오늘이나 지난 날만 된다옹: ${date(from)}")
        val lastResumed = plan.pauses.mapNotNull { it.resumedOn }.maxOrNull()
        if (lastResumed != null && from.isBefore(lastResumed)) botError("$name 은 ${date(lastResumed)} 에 다시 시작했다옹. 그 날부터 쉴 수 있다옹")
    }

    private fun checkUnused(chatId: Long, name: String) {
        if (habitRepository.findByChatIdAndName(chatId, name) != null) botError("이미 있는 습관이다옹: $name")
    }

    private fun validName(text: String): String {
        val name = text.singleSpaced()
        if (name.isEmpty()) botError("습관 이름이 비었다옹")
        if (name.length > Habit.NAME_LENGTH) botError("습관 이름은 ${Habit.NAME_LENGTH}자까지다옹")
        if (name.toLongOrNull() != null) botError("숫자만으로 된 이름은 쓸 수 없다옹 (id 와 헷갈린다옹)")
        return name
    }

    private fun validateReminder(minutes: Int?) {
        if (minutes != null && minutes !in 0..HabitScheduleText.MAX_REMIND_BEFORE) botError("알림은 0분 ~ 하루 전까지만 된다옹")
    }
}
