package com.nokchax.toy.bot.habit

import com.nokchax.toy.bot.telegram.SendException
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.habit.HabitReminderService
import com.nokchax.toy.common.habit.Reminder
import com.nokchax.toy.common.habit.TodayHabits
import com.nokchax.toy.common.logging.inJob
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Component
class HabitReminderJob(
    private val reminderService: HabitReminderService,
    private val sender: TelegramSender,
    private val clock: Clock,
    @Value("\${toy.habit.recap-time:19:00}") private val recapTime: LocalTime,
) {
    private val log = KotlinLogging.logger {}
    private val lock = ReentrantLock()

    @Scheduled(fixedDelayString = "\${toy.habit.sweep-interval:20s}")
    fun sweep() {
        inJob("habit-reminder") {
            sendReminders()
            sendRecaps()
        }
    }

    fun sendReminders(): Int {
        if (!sender.enabled) return 0
        return lock.withLock {
            val now = clock.now()
            reminderService.dueReminders(now).count { remind(it, now) }
        }
    }

    fun sendRecaps(): Int {
        if (!sender.enabled) return 0
        return lock.withLock {
            val now = clock.now()
            reminderService.recapChats(now, recapTime).count { recap(it, now) }
        }
    }

    /** 다시 보내면 될 실패만 남겨 두고, 보냈거나 보낼 것이 없거나 보낼 수 없으면 오늘 정리를 끝낸다 */
    private fun recap(chatId: Long, now: ZonedDateTime): Boolean {
        val sent = try {
            sendRecap(chatId, reminderService.recap(chatId, now))
        } catch (e: SendException) {
            log.warn { "습관 저녁 정리 발송 실패 (다시 안 보냄=${e.permanent}): ${e.message}" }
            if (!e.permanent) return false
            false
        }
        reminderService.recapped(chatId, now.toLocalDate())
        return sent
    }

    private fun sendRecap(chatId: Long, recap: TodayHabits): Boolean {
        if (recap.empty) return false
        sender.send(chatId, HabitFormats.recap(recap), HabitFormats.todayButtons(recap))
        return true
    }

    private fun remind(reminder: Reminder, now: ZonedDateTime): Boolean = try {
        val checkId = reminderService.checkIdOf(reminder.habitId, reminder.dueOn)
        val messageId = sender.send(reminder.chatId, HabitFormats.reminder(reminder, now.toLocalDate()), HabitFormats.reminderButtons(checkId))
        reminderService.reminded(reminder.habitId, reminder.dueOn, messageId, now)
        log.info { "습관 알림 보냄 #${reminder.habitId} ${reminder.name} ${reminder.dueOn} (message=$messageId)" }
        true
    } catch (e: SendException) {
        log.warn { "습관 알림 발송 실패 #${reminder.habitId}: ${e.message}" }
        false
    }
}
