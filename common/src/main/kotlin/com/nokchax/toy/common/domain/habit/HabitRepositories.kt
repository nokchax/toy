package com.nokchax.toy.common.domain.habit

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.LocalDate

interface HabitRepository : JpaRepository<Habit, Long> {
    fun findAllByChatIdOrderById(chatId: Long): List<Habit>

    fun findByChatIdAndName(chatId: Long, name: String): Habit?

    @Query("select distinct h.chatId from Habit h")
    fun findChatIds(): List<Long>
}

interface HabitScheduleRepository : JpaRepository<HabitSchedule, Long> {
    fun findAllByHabitIdIn(habitIds: Collection<Long>): List<HabitSchedule>

    @Modifying(flushAutomatically = true)
    @Query("delete from HabitSchedule s where s.habitId = :habitId")
    fun deleteAllByHabitId(habitId: Long)
}

interface HabitCheckRepository : JpaRepository<HabitCheck, Long> {
    fun findByHabitIdAndDueOn(habitId: Long, dueOn: LocalDate): HabitCheck?

    fun findAllByHabitIdInAndDueOnBetween(habitIds: Collection<Long>, from: LocalDate, to: LocalDate): List<HabitCheck>

    fun findByReminderMessageId(reminderMessageId: Int): HabitCheck?

    @Modifying(flushAutomatically = true)
    @Query("delete from HabitCheck c where c.habitId = :habitId")
    fun deleteAllByHabitId(habitId: Long)
}

interface HabitPauseRepository : JpaRepository<HabitPause, Long> {
    fun findAllByHabitIdInOrderByPausedOn(habitIds: Collection<Long>): List<HabitPause>

    @Modifying(flushAutomatically = true)
    @Query("delete from HabitPause p where p.habitId = :habitId")
    fun deleteAllByHabitId(habitId: Long)
}

interface HabitRecapRepository : JpaRepository<HabitRecap, Long> {
    fun existsByChatIdAndRecapOn(chatId: Long, recapOn: LocalDate): Boolean
}
