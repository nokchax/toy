package com.nokchax.toy.bot.habit

import com.nokchax.toy.bot.telegram.SendException
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.habit.HabitService
import com.nokchax.toy.common.habit.Reminder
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

/**
 * 습관 알림 (할 시각 · N분 전, 완료 · 쉼 버튼) 과 저녁 정리 (오늘 안 한 습관 + 이번 주에 채울 수 있는 습관).
 * 이미 완료했으면 알리지 않는다. 버튼 · 답장에 쓰려고 알림 메시지 id 를 기록에 남긴다.
 */
@Component
class HabitReminderJob(
    private val habitService: HabitService,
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

    /** 보낸 알림 수 */
    fun sendReminders(): Int {
        if (!sender.enabled) return 0
        return lock.withLock {
            val now = ZonedDateTime.now(clock)
            habitService.dueReminders(now).count { remind(it, now) }
        }
    }

    /** 저녁 정리를 보낸 채팅 수 (보낼 게 없으면 보내지 않고 오늘은 끝) */
    fun sendRecaps(): Int {
        if (!sender.enabled) return 0
        return lock.withLock {
            val now = ZonedDateTime.now(clock)
            habitService.recapChats(now, recapTime).count { chatId ->
                val recap = habitService.recap(chatId, now)
                val sent = if (recap.due.isEmpty() && recap.fillable.isEmpty()) {
                    false
                } else {
                    try {
                        sender.send(chatId, HabitFormats.recap(recap), HabitFormats.todayButtons(recap))
                        true
                    } catch (e: SendException) {
                        log.warn { "습관 저녁 정리 발송 실패 (다시 안 보냄=${e.permanent}): ${e.message}" }
                        if (!e.permanent) return@count false
                        false
                    }
                }
                habitService.recapped(chatId, now.toLocalDate())
                sent
            }
        }
    }

    private fun remind(reminder: Reminder, now: ZonedDateTime): Boolean = try {
        val checkId = habitService.checkIdOf(reminder.habitId, reminder.dueOn)
        val messageId = sender.send(reminder.chatId, HabitFormats.reminder(reminder, now.toLocalDate()), HabitFormats.reminderButtons(checkId))
        habitService.reminded(reminder.habitId, reminder.dueOn, messageId, now)
        log.info { "습관 알림 보냄 #${reminder.habitId} ${reminder.name} ${reminder.dueOn} (message=$messageId)" }
        true
    } catch (e: SendException) {
        // 다음 차례에 다시 (LATE_LIMIT 이 지나면 그만)
        log.warn { "습관 알림 발송 실패 #${reminder.habitId}: ${e.message}" }
        false
    }
}
