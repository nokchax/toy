package com.nokchax.toy.common.habit

import com.nokchax.toy.common.domain.habit.Habit
import com.nokchax.toy.common.domain.habit.HabitCheck
import com.nokchax.toy.common.domain.habit.HabitCheckRepository
import com.nokchax.toy.common.domain.habit.HabitCheckStatus
import com.nokchax.toy.common.domain.habit.HabitPause
import com.nokchax.toy.common.domain.habit.HabitPauseRepository
import com.nokchax.toy.common.domain.habit.HabitRecap
import com.nokchax.toy.common.domain.habit.HabitRecapRepository
import com.nokchax.toy.common.domain.habit.HabitRepository
import com.nokchax.toy.common.domain.habit.HabitSchedule
import com.nokchax.toy.common.domain.habit.HabitScheduleRepository
import com.nokchax.toy.common.exception.botError
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

@Service
class HabitService(
    private val habitRepository: HabitRepository,
    private val scheduleRepository: HabitScheduleRepository,
    private val checkRepository: HabitCheckRepository,
    private val pauseRepository: HabitPauseRepository,
    private val recapRepository: HabitRecapRepository,
) {
    private val log = KotlinLogging.logger {}

    @Transactional(readOnly = true)
    fun list(chatId: Long): List<HabitView> = plansOf(habitRepository.findAllByChatIdOrderById(chatId)).map { view(it) }

    @Transactional(readOnly = true)
    fun get(chatId: Long, ref: String): HabitView = view(planOf(habit(chatId, ref)))

    @Transactional
    fun add(chatId: Long, name: String, schedule: List<ScheduleSlot>, remindBeforeMinutes: Int?, today: LocalDate): HabitView {
        val normalized = normalize(name)
        if (habitRepository.findByChatIdAndName(chatId, normalized) != null) botError("이미 있는 습관이다옹: $normalized")
        validateReminder(remindBeforeMinutes)
        val habit = habitRepository.save(Habit(chatId, normalized, remindBeforeMinutes, today))
        val saved = saveSchedule(habit.id, schedule)
        log.info { "습관 등록 #${habit.id} $normalized (${HabitScheduleText.format(byDay(saved))}, ${HabitScheduleText.reminderText(remindBeforeMinutes)})" }
        return view(Plan(habit, saved, emptyList()))
    }

    @Transactional
    fun update(chatId: Long, ref: String, name: String?, schedule: List<ScheduleSlot>?, reminder: ReminderSetting?): HabitView {
        val plan = planOf(habit(chatId, ref))
        val habit = plan.habit
        name?.let { normalize(it) }?.takeIf { it != habit.name }?.let { newName ->
            if (habitRepository.findByChatIdAndName(chatId, newName) != null) botError("이미 있는 습관이다옹: $newName")
            habit.rename(newName)
        }
        reminder?.let {
            validateReminder(it.minutes)
            habit.changeReminder(it.minutes)
        }
        val schedules = if (schedule != null) {
            scheduleRepository.deleteAllByHabitId(habit.id)
            saveSchedule(habit.id, schedule)
        } else {
            plan.schedule
        }
        log.info { "습관 수정 #${habit.id} ${habit.name}" }
        return view(Plan(habit, schedules, plan.pauses))
    }

    @Transactional
    fun delete(chatId: Long, ref: String): HabitView {
        val habit = habit(chatId, ref)
        val before = view(planOf(habit))
        checkRepository.deleteAllByHabitId(habit.id)
        scheduleRepository.deleteAllByHabitId(habit.id)
        pauseRepository.deleteAllByHabitId(habit.id)
        habitRepository.delete(habit)
        log.info { "습관 삭제 #${habit.id} ${habit.name}" }
        return before
    }

    @Transactional
    fun pause(chatId: Long, ref: String, from: LocalDate, today: LocalDate): HabitView {
        val plan = planOf(habit(chatId, ref))
        val habit = plan.habit
        plan.openPause?.let { botError("${habit.name} 은 ${it.pausedOn.label()} 부터 쉬는 중이다옹") }
        if (from.isAfter(today)) botError("쉬기 시작하는 날은 오늘이나 지난 날만 된다옹: ${from.label()}")
        plan.pauses.mapNotNull { it.resumedOn }.maxOrNull()?.takeIf { from.isBefore(it) }?.let {
            botError("${habit.name} 은 ${it.label()} 에 다시 시작했다옹. 그 날부터 쉴 수 있다옹")
        }
        val pause = pauseRepository.save(HabitPause(habit.id, from))
        log.info { "습관 쉬기 #${habit.id} ${habit.name} $from 부터" }
        return view(Plan(habit, plan.schedule, plan.pauses + pause))
    }

    @Transactional
    fun resume(chatId: Long, ref: String, today: LocalDate): HabitView {
        val plan = planOf(habit(chatId, ref))
        val habit = plan.habit
        val pause = plan.openPause ?: botError("${habit.name} 은 쉬는 중이 아니다옹")
        val pauses = if (pause.pausedOn.isBefore(today)) {
            pause.resume(today)
            plan.pauses
        } else {
            pauseRepository.delete(pause)
            plan.pauses - pause
        }
        log.info { "습관 다시 시작 #${habit.id} ${habit.name} $today (${pause.pausedOn} 부터 쉼)" }
        return view(Plan(habit, plan.schedule, pauses))
    }

    @Transactional(readOnly = true)
    fun today(chatId: Long, today: LocalDate): TodayHabits {
        val plans = plansOf(habitRepository.findAllByChatIdOrderById(chatId))
        val checks = checksOf(plans, monday(today), today)
        val due = plans.mapNotNull { plan ->
            val time = plan.dueTime(today) ?: return@mapNotNull null
            val check = checks[plan.habit.id to today]
            TodayHabit(view(plan), time, status(check, today, today), check?.comment)
        }.sortedBy { it.time }
        return TodayHabits(today, due, fillable(plans, checks, today))
    }

    @Transactional
    fun done(chatId: Long, ref: String, on: LocalDate, comment: String?, now: ZonedDateTime): CheckResult {
        val plan = planOf(habit(chatId, ref))
        val habit = plan.habit
        val dueOn = target(plan, on) ?: botError(notDue(plan, on))
        val check = checkOf(habit.id, dueOn)
        check.done(now, on)
        comment?.let { check.comment(trimComment(it)) }
        log.info { "습관 완료 #${habit.id} ${habit.name} ${dueOn}${if (dueOn != on) " ($on 에 채움)" else ""}" }
        return result(plan, check)
    }

    @Transactional
    fun doneByCheck(chatId: Long, checkId: Long, now: ZonedDateTime): CheckResult {
        val (habit, check) = checkOf(chatId, checkId)
        if (check.status != HabitCheckStatus.DONE) {
            check.done(now, now.toLocalDate())
            log.info { "습관 완료 #${habit.id} ${habit.name} ${check.dueOn} (알림 버튼)" }
        }
        return result(planOf(habit), check)
    }

    @Transactional
    fun skip(chatId: Long, ref: String, on: LocalDate, now: ZonedDateTime): CheckResult {
        val plan = planOf(habit(chatId, ref))
        val habit = plan.habit
        if (plan.dueTime(on) == null) botError(if (plan.paused(on)) pausedText(plan, on) else "${on.label()} 은 ${habit.name} 하는 날이 아니다옹")
        return skipped(plan, checkOf(habit.id, on), now, on).also { log.info { "습관 쉼 #${habit.id} ${habit.name} $on" } }
    }

    @Transactional
    fun skipByCheck(chatId: Long, checkId: Long, now: ZonedDateTime): CheckResult {
        val (habit, check) = checkOf(chatId, checkId)
        if (check.status == HabitCheckStatus.DONE) return result(planOf(habit), check)
        return skipped(planOf(habit), check, now, now.toLocalDate())
    }

    private fun skipped(plan: Plan, check: HabitCheck, now: ZonedDateTime, on: LocalDate): CheckResult {
        if (check.status == HabitCheckStatus.DONE) botError("${check.dueOn.label()} ${plan.habit.name} 은 이미 했다옹 (되돌리려면 undo)")
        check.skip(now, on)
        return result(plan, check)
    }

    @Transactional
    fun undo(chatId: Long, ref: String, on: LocalDate): CheckResult {
        val habit = habit(chatId, ref)
        val check = closedOn(habit, on) ?: botError("${on.label()} 에 남긴 ${habit.name} 기록이 없다옹")
        check.reopen()
        log.info { "습관 되돌림 #${habit.id} ${habit.name} ${check.dueOn}" }
        return result(planOf(habit), check)
    }

    @Transactional
    fun comment(chatId: Long, ref: String, on: LocalDate, text: String): CheckResult {
        val habit = habit(chatId, ref)
        val check = closedOn(habit, on)
            ?: checkRepository.findByHabitIdAndDueOn(habit.id, on)
            ?: botError("${on.label()} 에 남긴 ${habit.name} 기록이 없다옹. 먼저 완료해줘라옹 (완료할 때 코멘트를 같이 줘도 된다옹)")
        check.comment(trimComment(text).ifEmpty { null })
        return result(planOf(habit), check)
    }

    @Transactional
    fun replyToReminder(chatId: Long, messageId: Int, text: String, now: ZonedDateTime): CheckResult? {
        val check = checkRepository.findByReminderMessageId(messageId) ?: return null
        val habit = habitRepository.findById(check.habitId).orElse(null)?.takeIf { it.chatId == chatId } ?: return null
        if (check.status == HabitCheckStatus.PENDING) check.done(now, now.toLocalDate())
        check.comment(trimComment(text))
        log.info { "습관 코멘트 #${habit.id} ${habit.name} ${check.dueOn} (알림 답장)" }
        return result(planOf(habit), check)
    }

    @Transactional(readOnly = true)
    fun history(chatId: Long, ref: String, from: LocalDate, to: LocalDate, today: LocalDate): HabitHistory {
        if (to.isBefore(from)) botError("끝 날짜($to)가 시작 날짜($from)보다 앞이다옹")
        if (Duration.between(from.atStartOfDay(), to.atStartOfDay()).toDays() > MAX_HISTORY_DAYS) botError("기록은 한 번에 ${MAX_HISTORY_DAYS}일까지 볼 수 있다옹")
        return historyOf(planOf(habit(chatId, ref)), from, to, today)
    }

    @Transactional(readOnly = true)
    fun histories(chatId: Long, from: LocalDate, to: LocalDate, today: LocalDate): List<HabitHistory> = plansOf(habitRepository.findAllByChatIdOrderById(chatId)).map { historyOf(it, from, to, today) }

    @Transactional(readOnly = true)
    fun dueReminders(now: ZonedDateTime): List<Reminder> {
        val today = now.toLocalDate()
        val plans = plansOf(habitRepository.findAll().filter { it.remindBeforeMinutes != null })
        if (plans.isEmpty()) return emptyList()
        val checks = checksOf(plans, today.minusDays(1), today.plusDays(1))
        val local = now.toLocalDateTime()
        return plans.flatMap { plan ->
            val habit = plan.habit
            listOf(today.minusDays(1), today, today.plusDays(1)).mapNotNull { date ->
                val time = plan.dueTime(date) ?: return@mapNotNull null
                val remindAt = date.atTime(time).minusMinutes(habit.remindBeforeMinutes!!.toLong())
                if (remindAt.isAfter(local) || !local.isBefore(remindAt.plus(LATE_LIMIT))) return@mapNotNull null
                val check = checks[habit.id to date]
                if (check != null && (check.closed || check.remindedAt != null)) return@mapNotNull null
                Reminder(habit.id, habit.chatId, habit.name, date, time)
            }
        }
    }

    @Transactional
    fun reminded(habitId: Long, dueOn: LocalDate, messageId: Int, now: ZonedDateTime): Long {
        val check = checkOf(habitId, dueOn)
        check.reminded(now, messageId)
        return check.id
    }

    @Transactional
    fun checkIdOf(habitId: Long, dueOn: LocalDate): Long = checkOf(habitId, dueOn).id

    @Transactional(readOnly = true)
    fun recapChats(now: ZonedDateTime, recapTime: LocalTime): List<Long> {
        if (now.toLocalTime().isBefore(recapTime)) return emptyList()
        return habitRepository.findChatIds().filter { !recapRepository.existsByChatIdAndRecapOn(it, now.toLocalDate()) }
    }

    @Transactional(readOnly = true)
    fun recap(chatId: Long, now: ZonedDateTime): TodayHabits {
        val today = today(chatId, now.toLocalDate())
        return today.copy(due = today.due.filter { it.status == HabitDayStatus.PENDING && !it.time.isAfter(now.toLocalTime()) })
    }

    @Transactional
    fun recapped(chatId: Long, on: LocalDate) {
        if (!recapRepository.existsByChatIdAndRecapOn(chatId, on)) recapRepository.save(HabitRecap(chatId, on))
    }

    private fun target(plan: Plan, on: LocalDate): LocalDate? {
        fun open(date: LocalDate) = plan.dueTime(date) != null && checkRepository.findByHabitIdAndDueOn(plan.habit.id, date)?.closed != true
        if (open(on)) return on
        if (plan.daily) return null
        return earlierThisWeek(on).firstOrNull { open(it) }
    }

    private fun notDue(plan: Plan, on: LocalDate): String = when {
        plan.dueTime(on) != null -> "${on.label()} ${plan.habit.name} 은 이미 남겼다옹 (되돌리려면 undo)"
        plan.paused(on) -> pausedText(plan, on)
        plan.daily -> "${on.label()} 은 ${plan.habit.name} 하는 날이 아니다옹"
        else -> "${on.label()} 은 ${plan.habit.name} 하는 날이 아니고, 이번 주에 채울 날도 없다옹"
    }

    private fun pausedText(plan: Plan, on: LocalDate) = "${on.label()} 은 ${plan.habit.name} 을 쉬는 기간이다옹 (다시 하려면 resume)"

    private fun earlierThisWeek(date: LocalDate) = days(monday(date), date.minusDays(1))

    private fun days(from: LocalDate, to: LocalDate) = generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }

    private fun closedOn(habit: Habit, on: LocalDate): HabitCheck? = checkRepository.findAllByHabitIdInAndDueOnBetween(listOf(habit.id), monday(on), on)
        .filter { it.closed && (it.doneOn ?: it.dueOn) == on }
        .maxByOrNull { it.doneAt ?: it.updatedAt }

    private fun fillable(plans: List<Plan>, checks: Map<Pair<Long, LocalDate>, HabitCheck>, today: LocalDate): List<FillableDay> = plans.flatMap { plan ->
        if (plan.daily) return@flatMap emptyList()
        earlierThisWeek(today)
            .filter { plan.dueTime(it) != null && checks[plan.habit.id to it]?.closed != true }
            .map { FillableDay(plan.habit.id, plan.habit.name, it) }
            .toList()
    }

    private fun historyOf(plan: Plan, from: LocalDate, to: LocalDate, today: LocalDate): HabitHistory {
        val start = minOf(from, plan.habit.startsOn)
        val checks = checkRepository.findAllByHabitIdInAndDueOnBetween(listOf(plan.habit.id), start, to).associateBy { it.dueOn }
        fun state(date: LocalDate): HabitDay {
            val check = checks[date]
            val status = when {
                plan.scheduledTime(date) == null -> HabitDayStatus.OFF
                check?.closed != true && plan.paused(date) -> HabitDayStatus.PAUSED
                else -> status(check, date, today)
            }
            return HabitDay(date, status, check?.doneOn, check?.doneAt, check?.comment)
        }
        val all = days(start, minOf(to, today)).map { state(it) }.toList()
        val shown = days(from, to).map { state(it) }.toList()

        var best = 0
        var run = 0
        for (day in all) {
            if (day.status.done) best = maxOf(best, ++run)
            if (day.status == HabitDayStatus.MISSED) run = 0
        }
        val counted = shown.filter { it.status.counted }
        val done = counted.count { it.status.done }
        return HabitHistory(view(plan), shown, done, counted.size, if (counted.isEmpty()) null else done * 100 / counted.size, run, best)
    }

    private fun status(check: HabitCheck?, date: LocalDate, today: LocalDate): HabitDayStatus = when {
        check?.status == HabitCheckStatus.DONE -> if (check.doneOn?.isAfter(date) == true) HabitDayStatus.MADE_UP else HabitDayStatus.DONE
        check?.status == HabitCheckStatus.SKIPPED -> HabitDayStatus.SKIPPED
        date.isBefore(today) -> HabitDayStatus.MISSED
        date == today -> HabitDayStatus.PENDING
        else -> HabitDayStatus.UPCOMING
    }

    private fun result(plan: Plan, check: HabitCheck) = CheckResult(
        checkId = check.id,
        habit = view(plan),
        dueOn = check.dueOn,
        status = check.status,
        doneOn = check.doneOn,
        doneAt = check.doneAt,
        comment = check.comment,
    )

    private fun checkOf(habitId: Long, dueOn: LocalDate): HabitCheck = checkRepository.findByHabitIdAndDueOn(habitId, dueOn) ?: checkRepository.save(HabitCheck(habitId, dueOn))

    private fun checkOf(chatId: Long, checkId: Long): Pair<Habit, HabitCheck> {
        val check = checkRepository.findById(checkId).orElse(null) ?: botError("없는 습관 기록이다옹: #$checkId")
        val habit = habitRepository.findById(check.habitId).orElse(null)?.takeIf { it.chatId == chatId } ?: botError("없는 습관 기록이다옹: #$checkId")
        return habit to check
    }

    private fun checksOf(plans: List<Plan>, from: LocalDate, to: LocalDate): Map<Pair<Long, LocalDate>, HabitCheck> {
        if (plans.isEmpty()) return emptyMap()
        return checkRepository.findAllByHabitIdInAndDueOnBetween(plans.map { it.habit.id }, from, to).associateBy { it.habitId to it.dueOn }
    }

    private fun plansOf(habits: List<Habit>): List<Plan> {
        if (habits.isEmpty()) return emptyList()
        val ids = habits.map { it.id }
        val schedules = scheduleRepository.findAllByHabitIdIn(ids).groupBy { it.habitId }
        val pauses = pauseRepository.findAllByHabitIdInOrderByPausedOn(ids).groupBy { it.habitId }
        return habits.map { Plan(it, schedules[it.id].orEmpty(), pauses[it.id].orEmpty()) }
    }

    private fun planOf(habit: Habit): Plan = plansOf(listOf(habit)).single()

    private fun saveSchedule(habitId: Long, slots: List<ScheduleSlot>): List<HabitSchedule> {
        if (slots.isEmpty()) botError(HabitScheduleText.USAGE)
        val byDay = slots.flatMap { slot -> slot.days.map { it to slot.time } }
        if (byDay.map { it.first }.toSet().size != byDay.size) botError("같은 요일이 두 번 들어갔다옹 (요일마다 시각 하나)")
        return scheduleRepository.saveAll(byDay.map { (day, time) -> HabitSchedule(habitId, day.value, time) })
    }

    private fun spaces(text: String) = text.trim().replace(Regex("\\s+"), " ")

    private fun habit(chatId: Long, ref: String): Habit {
        val trimmed = spaces(ref).removePrefix("#")
        trimmed.toLongOrNull()?.let { id -> habitRepository.findById(id).orElse(null)?.takeIf { it.chatId == chatId }?.let { return it } }
        habitRepository.findByChatIdAndName(chatId, trimmed)?.let { return it }
        val found = habitRepository.findAllByChatIdOrderById(chatId).filter { it.name.contains(trimmed, ignoreCase = true) }
        return when (found.size) {
            1 -> found.single()
            0 -> botError("없는 습관이다옹: $trimmed")
            else -> botError("[$trimmed] 이 든 습관이 여럿이다옹: ${found.joinToString { it.name }}")
        }
    }

    private fun normalize(name: String): String {
        val trimmed = spaces(name)
        if (trimmed.isEmpty()) botError("습관 이름이 비었다옹")
        if (trimmed.length > Habit.NAME_LENGTH) botError("습관 이름은 ${Habit.NAME_LENGTH}자까지다옹")
        if (trimmed.toLongOrNull() != null) botError("숫자만으로 된 이름은 쓸 수 없다옹 (id 와 헷갈린다옹)")
        return trimmed
    }

    private fun validateReminder(minutes: Int?) {
        if (minutes != null && (minutes < 0 || minutes > HabitScheduleText.MAX_REMIND_BEFORE)) botError("알림은 0분 ~ 하루 전까지만 된다옹")
    }

    private fun trimComment(text: String) = text.trim().take(HabitCheck.COMMENT_LENGTH)

    private fun view(plan: Plan): HabitView {
        val habit = plan.habit
        val byDay = byDay(plan.schedule)
        return HabitView(
            id = habit.id,
            name = habit.name,
            schedule = HabitScheduleText.format(byDay),
            times = byDay.mapKeys { it.key.name }.mapValues { it.value.toString() },
            daily = plan.daily,
            remindBeforeMinutes = habit.remindBeforeMinutes,
            reminder = HabitScheduleText.reminderText(habit.remindBeforeMinutes),
            startsOn = habit.startsOn,
            pausedOn = plan.openPause?.pausedOn,
        )
    }

    private fun byDay(schedule: List<HabitSchedule>): Map<DayOfWeek, LocalTime> = schedule.sortedBy { it.dayOfWeek }.associate { it.day to it.time }

    private fun LocalDate.label() = HabitScheduleText.date(this)

    private class Plan(val habit: Habit, val schedule: List<HabitSchedule>, val pauses: List<HabitPause>) {
        val daily: Boolean get() = schedule.size == DayOfWeek.entries.size

        val openPause: HabitPause? get() = pauses.firstOrNull { it.open }

        fun scheduledTime(date: LocalDate): LocalTime? = schedule.firstOrNull { it.day == date.dayOfWeek }?.time?.takeIf { habit.started(date) }

        fun paused(date: LocalDate): Boolean = pauses.any { it.covers(date) }

        fun dueTime(date: LocalDate): LocalTime? = scheduledTime(date)?.takeIf { !paused(date) }
    }

    companion object {
        val LATE_LIMIT: Duration = Duration.ofHours(2)
        const val MAX_HISTORY_DAYS = 400L

        fun monday(date: LocalDate): LocalDate = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    }
}
