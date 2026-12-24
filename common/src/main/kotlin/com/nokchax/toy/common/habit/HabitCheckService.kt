package com.nokchax.toy.common.habit

import com.nokchax.toy.common.domain.habit.Habit
import com.nokchax.toy.common.domain.habit.HabitCheck
import com.nokchax.toy.common.domain.habit.HabitCheckRepository
import com.nokchax.toy.common.domain.habit.HabitCheckStatus
import com.nokchax.toy.common.domain.habit.HabitRepository
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.habit.HabitScheduleText.date
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.ZonedDateTime

/** 완료 · 쉼 · 되돌리기 · 코멘트 */
@Service
class HabitCheckService(
    private val plans: HabitPlanReader,
    private val checks: HabitCheckStore,
    private val checkRepository: HabitCheckRepository,
    private val habitRepository: HabitRepository,
) {
    private val log = KotlinLogging.logger {}

    @Transactional
    fun done(chatId: Long, ref: String, on: LocalDate, comment: String?, now: ZonedDateTime): CheckResult {
        val plan = plans.find(chatId, ref)
        val dueOn = dayToFill(plan, on) ?: botError(notDue(plan, on))
        val check = checks.findOrCreate(plan.habit.id, dueOn)
        check.done(now, on)
        comment?.let { check.comment(trimComment(it)) }
        log.info { "습관 완료 ${plan.habit.label()} ${dueOn}${if (dueOn != on) " ($on 에 채움)" else ""}" }
        return CheckResult.of(plan, check)
    }

    @Transactional
    fun doneByCheck(chatId: Long, checkId: Long, now: ZonedDateTime): CheckResult {
        val (habit, check) = habitAndCheck(chatId, checkId)
        if (check.status != HabitCheckStatus.DONE) {
            check.done(now, now.toLocalDate())
            log.info { "습관 완료 ${habit.label()} ${check.dueOn} (알림 버튼)" }
        }
        return CheckResult.of(plans.of(habit), check)
    }

    @Transactional
    fun skip(chatId: Long, ref: String, on: LocalDate, comment: String?, now: ZonedDateTime): CheckResult {
        val plan = plans.find(chatId, ref)
        if (plan.dueTime(on) == null) botError(notScheduled(plan, on))
        val check = checks.findOrCreate(plan.habit.id, on)
        if (check.status == HabitCheckStatus.DONE) botError("${date(check.dueOn)} ${plan.habit.name} 은 이미 했다옹 (되돌리려면 undo)")
        check.skip(now, on)
        comment?.let { check.comment(trimComment(it).ifEmpty { null }) }
        log.info { "습관 쉼 ${plan.habit.label()} $on" }
        return CheckResult.of(plan, check)
    }

    /** 이미 완료했으면 그대로 둔다 */
    @Transactional
    fun skipByCheck(chatId: Long, checkId: Long, now: ZonedDateTime): CheckResult {
        val (habit, check) = habitAndCheck(chatId, checkId)
        if (check.status != HabitCheckStatus.DONE) check.skip(now, now.toLocalDate())
        return CheckResult.of(plans.of(habit), check)
    }

    @Transactional
    fun undo(chatId: Long, ref: String, on: LocalDate): CheckResult {
        val habit = plans.habit(chatId, ref)
        val check = checks.closedOn(habit.id, on) ?: botError("${date(on)} 에 남긴 ${habit.name} 기록이 없다옹")
        check.reopen()
        log.info { "습관 되돌림 ${habit.label()} ${check.dueOn}" }
        return CheckResult.of(plans.of(habit), check)
    }

    @Transactional
    fun comment(chatId: Long, ref: String, on: LocalDate, text: String): CheckResult {
        val habit = plans.habit(chatId, ref)
        val check = checks.closedOn(habit.id, on)
            ?: checkRepository.findByHabitIdAndDueOn(habit.id, on)
            ?: botError("${date(on)} 에 남긴 ${habit.name} 기록이 없다옹. 먼저 완료해줘라옹 (완료할 때 코멘트를 같이 줘도 된다옹)")
        check.comment(trimComment(text).ifEmpty { null })
        return CheckResult.of(plans.of(habit), check)
    }

    /** 알림 메시지에 답장하면 완료하고 그 글을 코멘트로 남긴다. 습관 알림이 아니면 null */
    @Transactional
    fun replyToReminder(chatId: Long, messageId: Int, text: String, now: ZonedDateTime): CheckResult? {
        val check = checkRepository.findByReminderMessageId(messageId) ?: return null
        val habit = habitOf(chatId, check) ?: return null
        if (check.status == HabitCheckStatus.PENDING) check.done(now, now.toLocalDate())
        check.comment(trimComment(text))
        log.info { "습관 코멘트 ${habit.label()} ${check.dueOn} (알림 답장)" }
        return CheckResult.of(plans.of(habit), check)
    }

    /** [on] 의 몫이 남았으면 그 날, 아니면 이번 주에 놓친 가장 이른 날 */
    private fun dayToFill(plan: HabitPlan, on: LocalDate): LocalDate? {
        fun closed(date: LocalDate) = checkRepository.findByHabitIdAndDueOn(plan.habit.id, date)?.closed == true
        if (plan.dueTime(on) != null && !closed(on)) return on
        return plan.fillableDays(on) { closed(it) }.firstOrNull()
    }

    private fun notDue(plan: HabitPlan, on: LocalDate): String = when {
        plan.dueTime(on) != null -> "${date(on)} ${plan.habit.name} 은 이미 남겼다옹 (되돌리려면 undo)"
        plan.daily || plan.paused(on) -> notScheduled(plan, on)
        else -> "${date(on)} 은 ${plan.habit.name} 하는 날이 아니고, 이번 주에 채울 날도 없다옹"
    }

    private fun notScheduled(plan: HabitPlan, on: LocalDate): String {
        if (plan.paused(on)) return "${date(on)} 은 ${plan.habit.name} 을 쉬는 기간이다옹 (다시 하려면 resume)"
        return "${date(on)} 은 ${plan.habit.name} 하는 날이 아니다옹"
    }

    private fun habitAndCheck(chatId: Long, checkId: Long): Pair<Habit, HabitCheck> {
        val check = checkRepository.findById(checkId).orElse(null)
        val habit = check?.let { habitOf(chatId, it) } ?: botError("없는 습관 기록이다옹: #$checkId")
        return habit to check
    }

    private fun habitOf(chatId: Long, check: HabitCheck): Habit? = habitRepository.findById(check.habitId).orElse(null)?.takeIf { it.chatId == chatId }

    private fun trimComment(text: String) = text.trim().take(HabitCheck.COMMENT_LENGTH)
}
