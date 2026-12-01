package com.nokchax.toy.common.habit

import com.nokchax.toy.common.domain.habit.Habit
import com.nokchax.toy.common.domain.habit.HabitCheck
import com.nokchax.toy.common.domain.habit.HabitCheckRepository
import com.nokchax.toy.common.domain.habit.HabitCheckStatus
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

/**
 * 습관 등록 · 수정 · 삭제, 오늘 할 습관, 완료 · 쉼 · 되돌리기 · 코멘트, 기록 (잔디), 알림 · 저녁 정리 대상.
 * 날짜는 모두 한국 시간. 못한 날은 저장하지 않고 계산한다 (해야 하는 날이 지났는데 완료 · 쉼이 없음).
 *
 * 그 주 안에 채우기: 매일 하는 습관이 아니면, 해야 하는 날을 놓쳐도 그 주(월요일 시작) 남은 날에 하면 그 날을 채운다.
 * 완료는 오늘 할 몫이 먼저, 없거나 이미 했으면 이번 주에 놓친 날 중 가장 이른 날을 채운다.
 */
@Service
class HabitService(
    private val habitRepository: HabitRepository,
    private val scheduleRepository: HabitScheduleRepository,
    private val checkRepository: HabitCheckRepository,
    private val recapRepository: HabitRecapRepository,
) {
    private val log = KotlinLogging.logger {}

    // ---------- 등록 · 수정 · 삭제 ----------

    @Transactional(readOnly = true)
    fun list(chatId: Long): List<HabitView> {
        val habits = habitRepository.findAllByChatIdOrderById(chatId)
        val schedules = schedulesOf(habits)
        return habits.map { view(it, schedules[it.id].orEmpty()) }
    }

    @Transactional(readOnly = true)
    fun get(chatId: Long, ref: String): HabitView = habit(chatId, ref).let { view(it, schedulesOf(listOf(it))[it.id].orEmpty()) }

    /** remindBeforeMinutes: 0 = 제시간 (기본), null = 알리지 않음 */
    @Transactional
    fun add(chatId: Long, name: String, schedule: List<ScheduleSlot>, remindBeforeMinutes: Int?, today: LocalDate): HabitView {
        val normalized = normalize(name)
        if (habitRepository.findByChatIdAndName(chatId, normalized) != null) botError("이미 있는 습관이다옹: $normalized")
        validateReminder(remindBeforeMinutes)
        val habit = habitRepository.save(Habit(chatId, normalized, remindBeforeMinutes, today))
        val saved = saveSchedule(habit.id, schedule)
        log.info { "습관 등록 #${habit.id} $normalized (${HabitScheduleText.format(byDay(saved))}, ${HabitScheduleText.reminderText(remindBeforeMinutes)})" }
        return view(habit, saved)
    }

    /** 넘긴 것만 바꾼다. reminder 가 null 이면 알림은 그대로 */
    @Transactional
    fun update(chatId: Long, ref: String, name: String?, schedule: List<ScheduleSlot>?, reminder: ReminderSetting?): HabitView {
        val habit = habit(chatId, ref)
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
            schedulesOf(listOf(habit))[habit.id].orEmpty()
        }
        log.info { "습관 수정 #${habit.id} ${habit.name}" }
        return view(habit, schedules)
    }

    /** 습관과 기록을 모두 지운다 */
    @Transactional
    fun delete(chatId: Long, ref: String): HabitView {
        val habit = habit(chatId, ref)
        val before = view(habit, schedulesOf(listOf(habit))[habit.id].orEmpty())
        checkRepository.deleteAllByHabitId(habit.id)
        scheduleRepository.deleteAllByHabitId(habit.id)
        habitRepository.delete(habit)
        log.info { "습관 삭제 #${habit.id} ${habit.name}" }
        return before
    }

    // ---------- 오늘 ----------

    /** 오늘 해야 하는 습관 (시각 순) + 이번 주에 채울 수 있는 놓친 날 */
    @Transactional(readOnly = true)
    fun today(chatId: Long, today: LocalDate): TodayHabits {
        val habits = habitRepository.findAllByChatIdOrderById(chatId)
        val schedules = schedulesOf(habits)
        val checks = checksOf(habits, monday(today), today)
        val due = habits.mapNotNull { habit ->
            val time = schedules[habit.id].orEmpty().firstOrNull { it.day == today.dayOfWeek }?.time ?: return@mapNotNull null
            if (today.isBefore(habit.startsOn)) return@mapNotNull null
            val check = checks[habit.id to today]
            TodayHabit(view(habit, schedules[habit.id].orEmpty()), time, status(check, today, today), check?.comment)
        }.sortedBy { it.time }
        return TodayHabits(today, due, fillable(habits, schedules, checks, today))
    }

    // ---------- 완료 · 쉼 · 되돌리기 · 코멘트 ----------

    /**
     * 그 날(on, 보통 오늘) 한 것으로 남긴다. 오늘 할 몫이 있으면 그것, 아니면 이번 주에 놓친 가장 이른 날을 채운다.
     * comment 를 주면 함께 단다.
     */
    @Transactional
    fun done(chatId: Long, ref: String, on: LocalDate, comment: String?, now: ZonedDateTime): CheckResult {
        val habit = habit(chatId, ref)
        val schedule = schedulesOf(listOf(habit))[habit.id].orEmpty()
        val dueOn = target(habit, schedule, on) ?: botError(notDue(habit, schedule, on))
        val check = checkOf(habit.id, dueOn)
        check.done(now, on)
        comment?.let { check.comment(trimComment(it)) }
        log.info { "습관 완료 #${habit.id} ${habit.name} ${dueOn}${if (dueOn != on) " ($on 에 채움)" else ""}" }
        return result(habit, schedule, check)
    }

    /** 알림 · 정리 메시지 버튼: 그 날 몫을 바로 완료 (늦게 눌러도 그 날 것) */
    @Transactional
    fun doneByCheck(chatId: Long, checkId: Long, now: ZonedDateTime): CheckResult {
        val (habit, check) = checkOf(chatId, checkId)
        if (check.status == HabitCheckStatus.DONE) return result(habit, schedulesOf(listOf(habit))[habit.id].orEmpty(), check)
        check.done(now, now.toLocalDate())
        log.info { "습관 완료 #${habit.id} ${habit.name} ${check.dueOn} (알림 버튼)" }
        return result(habit, schedulesOf(listOf(habit))[habit.id].orEmpty(), check)
    }

    /** 그 날은 쉼 (못한 것과 따로 본다). 해야 하는 날만 */
    @Transactional
    fun skip(chatId: Long, ref: String, on: LocalDate, now: ZonedDateTime): CheckResult {
        val habit = habit(chatId, ref)
        val schedule = schedulesOf(listOf(habit))[habit.id].orEmpty()
        if (schedule.none { it.day == on.dayOfWeek } || on.isBefore(habit.startsOn)) botError("${on.label()} 은 ${habit.name} 하는 날이 아니다옹")
        val check = checkOf(habit.id, on)
        if (check.status == HabitCheckStatus.DONE) botError("${on.label()} ${habit.name} 은 이미 했다옹 (되돌리려면 undo)")
        check.skip(now, on)
        log.info { "습관 쉼 #${habit.id} ${habit.name} $on" }
        return result(habit, schedule, check)
    }

    @Transactional
    fun skipByCheck(chatId: Long, checkId: Long, now: ZonedDateTime): CheckResult {
        val (habit, check) = checkOf(chatId, checkId)
        if (check.status == HabitCheckStatus.DONE) botError("${check.dueOn.label()} ${habit.name} 은 이미 했다옹 (되돌리려면 undo)")
        check.skip(now, now.toLocalDate())
        return result(habit, schedulesOf(listOf(habit))[habit.id].orEmpty(), check)
    }

    /** 그 날 남긴 완료 · 쉼을 되돌린다 (그 날 채운 것 포함, 가장 최근 것) */
    @Transactional
    fun undo(chatId: Long, ref: String, on: LocalDate): CheckResult {
        val habit = habit(chatId, ref)
        val check = closedOn(habit, on) ?: botError("${on.label()} 에 남긴 ${habit.name} 기록이 없다옹")
        check.reopen()
        log.info { "습관 되돌림 #${habit.id} ${habit.name} ${check.dueOn}" }
        return result(habit, schedulesOf(listOf(habit))[habit.id].orEmpty(), check)
    }

    /** 그 날 남긴 기록(완료 · 쉼, 없으면 그 날 몫)에 코멘트를 단다. 빈 글이면 지운다 */
    @Transactional
    fun comment(chatId: Long, ref: String, on: LocalDate, text: String): CheckResult {
        val habit = habit(chatId, ref)
        val schedule = schedulesOf(listOf(habit))[habit.id].orEmpty()
        val check = closedOn(habit, on)
            ?: checkRepository.findByHabitIdAndDueOn(habit.id, on)
            ?: botError("${on.label()} 에 남긴 ${habit.name} 기록이 없다옹. 먼저 완료해줘라옹 (완료할 때 코멘트를 같이 줘도 된다옹)")
        check.comment(trimComment(text).ifEmpty { null })
        return result(habit, schedule, check)
    }

    /** 알림 메시지에 답장: 코멘트로 달고, 아직 안 했으면 완료로. 알림 메시지가 아니면 null */
    @Transactional
    fun replyToReminder(chatId: Long, messageId: Int, text: String, now: ZonedDateTime): CheckResult? {
        val check = checkRepository.findByReminderMessageId(messageId) ?: return null
        val habit = habitRepository.findById(check.habitId).orElse(null)?.takeIf { it.chatId == chatId } ?: return null
        if (check.status == HabitCheckStatus.PENDING) check.done(now, now.toLocalDate())
        check.comment(trimComment(text))
        log.info { "습관 코멘트 #${habit.id} ${habit.name} ${check.dueOn} (알림 답장)" }
        return result(habit, schedulesOf(listOf(habit))[habit.id].orEmpty(), check)
    }

    // ---------- 기록 ----------

    /** from ~ to 의 날마다 상태 + 달성률 · 연속 */
    @Transactional(readOnly = true)
    fun history(chatId: Long, ref: String, from: LocalDate, to: LocalDate, today: LocalDate): HabitHistory {
        if (to.isBefore(from)) botError("끝 날짜($to)가 시작 날짜($from)보다 앞이다옹")
        if (Duration.between(from.atStartOfDay(), to.atStartOfDay()).toDays() > MAX_HISTORY_DAYS) botError("기록은 한 번에 ${MAX_HISTORY_DAYS}일까지 볼 수 있다옹")
        val habit = habit(chatId, ref)
        return historyOf(habit, schedulesOf(listOf(habit))[habit.id].orEmpty(), from, to, today)
    }

    /** 습관마다 기록 (웹 잔디) */
    @Transactional(readOnly = true)
    fun histories(chatId: Long, from: LocalDate, to: LocalDate, today: LocalDate): List<HabitHistory> {
        val habits = habitRepository.findAllByChatIdOrderById(chatId)
        val schedules = schedulesOf(habits)
        return habits.map { historyOf(it, schedules[it.id].orEmpty(), from, to, today) }
    }

    // ---------- 알림 · 저녁 정리 (bot) ----------

    /** 지금 보낼 알림: 알릴 때가 됐고 (늦어도 LATE_LIMIT 안), 아직 알리지도 끝내지도 않은 것 */
    @Transactional(readOnly = true)
    fun dueReminders(now: ZonedDateTime): List<Reminder> {
        val today = now.toLocalDate()
        val habits = habitRepository.findAll().filter { it.remindBeforeMinutes != null }
        if (habits.isEmpty()) return emptyList()
        val schedules = schedulesOf(habits)
        val checks = checksOf(habits, today.minusDays(1), today.plusDays(1))
        val local = now.toLocalDateTime()
        return habits.flatMap { habit ->
            listOf(today.minusDays(1), today, today.plusDays(1)).mapNotNull { date ->
                val time = schedules[habit.id].orEmpty().firstOrNull { it.day == date.dayOfWeek }?.time ?: return@mapNotNull null
                if (date.isBefore(habit.startsOn)) return@mapNotNull null
                val remindAt = date.atTime(time).minusMinutes(habit.remindBeforeMinutes!!.toLong())
                if (remindAt.isAfter(local) || !local.isBefore(remindAt.plus(LATE_LIMIT))) return@mapNotNull null
                val check = checks[habit.id to date]
                if (check != null && (check.closed || check.remindedAt != null)) return@mapNotNull null
                Reminder(habit.id, habit.chatId, habit.name, date, time)
            }
        }
    }

    /** 알림을 보냈다. 버튼 · 답장에 쓸 기록 id */
    @Transactional
    fun reminded(habitId: Long, dueOn: LocalDate, messageId: Int, now: ZonedDateTime): Long {
        val check = checkOf(habitId, dueOn)
        check.reminded(now, messageId)
        return check.id
    }

    /** 그 날 기록 id (없으면 만든다). 알림을 보내기 전에 버튼에 넣는다 */
    @Transactional
    fun checkIdOf(habitId: Long, dueOn: LocalDate): Long = checkOf(habitId, dueOn).id

    /** 저녁 정리를 보낼 채팅: 정리 시각이 지났고 오늘 아직 안 보냄 */
    @Transactional(readOnly = true)
    fun recapChats(now: ZonedDateTime, recapTime: LocalTime): List<Long> {
        if (now.toLocalTime().isBefore(recapTime)) return emptyList()
        return habitRepository.findChatIds().filter { !recapRepository.existsByChatIdAndRecapOn(it, now.toLocalDate()) }
    }

    /** 저녁 정리 내용: 오늘 시각이 지났는데 안 한 습관 + 이번 주에 채울 수 있는 날. 둘 다 없으면 보낼 것 없음 */
    @Transactional(readOnly = true)
    fun recap(chatId: Long, now: ZonedDateTime): TodayHabits {
        val today = today(chatId, now.toLocalDate())
        return today.copy(due = today.due.filter { it.status == HabitDayStatus.PENDING && !it.time.isAfter(now.toLocalTime()) })
    }

    @Transactional
    fun recapped(chatId: Long, on: LocalDate) {
        if (!recapRepository.existsByChatIdAndRecapOn(chatId, on)) recapRepository.save(HabitRecap(chatId, on))
    }

    // ---------- 안쪽 ----------

    /**
     * 그 날(on) 완료로 채울 해야 하는 날. 오늘 몫이 남았으면 오늘,
     * 아니면(매일 하는 습관 제외) 이번 주 월요일 ~ 어제 중 놓친 가장 이른 날. 없으면 null
     */
    private fun target(habit: Habit, schedule: List<HabitSchedule>, on: LocalDate): LocalDate? {
        val days = schedule.map { it.day }.toSet()
        fun open(date: LocalDate) = !date.isBefore(habit.startsOn) && date.dayOfWeek in days &&
            checkRepository.findByHabitIdAndDueOn(habit.id, date)?.closed != true
        if (open(on)) return on
        if (days.size == DayOfWeek.entries.size) return null
        return generateSequence(monday(on)) { it.plusDays(1) }.takeWhile { it.isBefore(on) }.firstOrNull { open(it) }
    }

    private fun notDue(habit: Habit, schedule: List<HabitSchedule>, on: LocalDate): String {
        val scheduled = schedule.any { it.day == on.dayOfWeek } && !on.isBefore(habit.startsOn)
        return when {
            scheduled -> "${on.label()} ${habit.name} 은 이미 남겼다옹 (되돌리려면 undo)"
            schedule.size == DayOfWeek.entries.size -> "${on.label()} 은 ${habit.name} 하는 날이 아니다옹"
            else -> "${on.label()} 은 ${habit.name} 하는 날이 아니고, 이번 주에 채울 날도 없다옹"
        }
    }

    /** 그 날 남긴 완료 · 쉼 (그 날 채운 것 포함). 가장 최근 것 */
    private fun closedOn(habit: Habit, on: LocalDate): HabitCheck? = checkRepository.findAllByHabitIdInAndDueOnBetween(listOf(habit.id), monday(on), on)
        .filter { it.closed && (it.doneOn ?: it.dueOn) == on }
        .maxByOrNull { it.doneAt ?: it.updatedAt }

    private fun fillable(habits: List<Habit>, schedules: Map<Long, List<HabitSchedule>>, checks: Map<Pair<Long, LocalDate>, HabitCheck>, today: LocalDate): List<FillableDay> = habits.flatMap { habit ->
        val days = schedules[habit.id].orEmpty().map { it.day }.toSet()
        if (days.size == DayOfWeek.entries.size) return@flatMap emptyList()
        generateSequence(monday(today)) { it.plusDays(1) }.takeWhile { it.isBefore(today) }
            .filter { !it.isBefore(habit.startsOn) && it.dayOfWeek in days && checks[habit.id to it]?.closed != true }
            .map { FillableDay(habit.id, habit.name, it) }
            .toList()
    }

    private fun historyOf(habit: Habit, schedule: List<HabitSchedule>, from: LocalDate, to: LocalDate, today: LocalDate): HabitHistory {
        val days = schedule.map { it.day }.toSet()
        // 연속 일수는 시작일부터 센다
        val start = minOf(from, habit.startsOn)
        val checks = checkRepository.findAllByHabitIdInAndDueOnBetween(listOf(habit.id), start, to).associateBy { it.dueOn }
        fun state(date: LocalDate): HabitDay {
            val check = checks[date]
            val status = if (date.isBefore(habit.startsOn) || date.dayOfWeek !in days) HabitDayStatus.OFF else status(check, date, today)
            return HabitDay(date, status, check?.doneOn, check?.doneAt, check?.comment)
        }
        val all = generateSequence(start) { it.plusDays(1) }.takeWhile { !it.isAfter(minOf(to, today)) }.map { state(it) }.toList()
        val shown = generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.map { state(it) }.toList()

        var best = 0
        var run = 0
        for (day in all) {
            when (day.status) {
                HabitDayStatus.DONE, HabitDayStatus.MADE_UP -> {
                    run++
                    best = maxOf(best, run)
                }

                HabitDayStatus.MISSED -> run = 0

                else -> Unit
            }
        }
        val counted = shown.filter { it.status in COUNTED }
        val done = counted.count { it.status == HabitDayStatus.DONE || it.status == HabitDayStatus.MADE_UP }
        return HabitHistory(view(habit, schedule), shown, done, counted.size, if (counted.isEmpty()) null else done * 100 / counted.size, run, best)
    }

    private fun status(check: HabitCheck?, date: LocalDate, today: LocalDate): HabitDayStatus = when {
        check?.status == HabitCheckStatus.DONE -> if (check.doneOn?.isAfter(date) == true) HabitDayStatus.MADE_UP else HabitDayStatus.DONE
        check?.status == HabitCheckStatus.SKIPPED -> HabitDayStatus.SKIPPED
        date.isBefore(today) -> HabitDayStatus.MISSED
        date == today -> HabitDayStatus.PENDING
        else -> HabitDayStatus.UPCOMING
    }

    private fun result(habit: Habit, schedule: List<HabitSchedule>, check: HabitCheck) = CheckResult(
        checkId = check.id,
        habit = view(habit, schedule),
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

    private fun checksOf(habits: List<Habit>, from: LocalDate, to: LocalDate): Map<Pair<Long, LocalDate>, HabitCheck> = if (habits.isEmpty()) {
        emptyMap()
    } else {
        checkRepository.findAllByHabitIdInAndDueOnBetween(habits.map { it.id }, from, to).associateBy { it.habitId to it.dueOn }
    }

    private fun schedulesOf(habits: List<Habit>): Map<Long, List<HabitSchedule>> = if (habits.isEmpty()) {
        emptyMap()
    } else {
        scheduleRepository.findAllByHabitIdIn(habits.map { it.id }).groupBy { it.habitId }
    }

    private fun saveSchedule(habitId: Long, slots: List<ScheduleSlot>): List<HabitSchedule> {
        if (slots.isEmpty()) botError(HabitScheduleText.USAGE)
        val byDay = slots.flatMap { slot -> slot.days.map { it to slot.time } }
        if (byDay.map { it.first }.toSet().size != byDay.size) botError("같은 요일이 두 번 들어갔다옹 (요일마다 시각 하나)")
        return scheduleRepository.saveAll(byDay.map { (day, time) -> HabitSchedule(habitId, day.value, time) })
    }

    /** id(숫자) 또는 이름. 이름은 똑같은 것, 없으면 그 글이 든 습관이 하나일 때 */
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

    /** 앞뒤 공백을 떼고 여러 칸 띄어쓰기는 한 칸으로 ("아침  운동" → "아침 운동") */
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

    private fun view(habit: Habit, schedule: List<HabitSchedule>): HabitView {
        val byDay = byDay(schedule)
        return HabitView(
            id = habit.id,
            name = habit.name,
            schedule = HabitScheduleText.format(byDay),
            times = byDay.mapKeys { it.key.name }.mapValues { it.value.toString() },
            daily = byDay.size == DayOfWeek.entries.size,
            remindBeforeMinutes = habit.remindBeforeMinutes,
            reminder = HabitScheduleText.reminderText(habit.remindBeforeMinutes),
            startsOn = habit.startsOn,
        )
    }

    private fun byDay(schedule: List<HabitSchedule>): Map<DayOfWeek, LocalTime> = schedule.sortedBy { it.dayOfWeek }.associate { it.day to it.time }

    private fun LocalDate.label() = "$monthValue/$dayOfMonth(${HabitScheduleText.dayName(dayOfWeek)})"

    companion object {
        /** 알릴 때를 이만큼 넘기면 보내지 않는다 (봇이 꺼져 있다가 늦게 뜬 경우) */
        val LATE_LIMIT: Duration = Duration.ofHours(2)
        const val MAX_HISTORY_DAYS = 400L
        private val COUNTED = setOf(HabitDayStatus.DONE, HabitDayStatus.MADE_UP, HabitDayStatus.MISSED)

        fun monday(date: LocalDate): LocalDate = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    }
}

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

enum class HabitDayStatus {
    /** 해야 하는 날 아님 (또는 시작 전) */
    OFF,
    DONE,

    /** 그 주 다른 날에 채움 */
    MADE_UP,
    SKIPPED,
    MISSED,

    /** 오늘, 아직 */
    PENDING,
    UPCOMING,
}

data class TodayHabit(val habit: HabitView, val time: LocalTime, val status: HabitDayStatus, val comment: String?)

/** 이번 주에 놓쳐서 아직 채울 수 있는 날 */
data class FillableDay(val habitId: Long, val name: String, val dueOn: LocalDate)

data class TodayHabits(val date: LocalDate, val due: List<TodayHabit>, val fillable: List<FillableDay>)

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
