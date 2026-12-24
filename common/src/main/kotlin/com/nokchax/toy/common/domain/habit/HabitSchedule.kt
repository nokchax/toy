package com.nokchax.toy.common.domain.habit

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.DayOfWeek
import java.time.LocalTime

@Entity
@Table(name = "habit_schedules")
class HabitSchedule(
    @Column(nullable = false)
    val habitId: Long,

    @Column(nullable = false)
    val dayOfWeek: Int,

    @Column(name = "time_of_day", nullable = false)
    val time: LocalTime,
) : BaseEntity() {
    val day: DayOfWeek get() = DayOfWeek.of(dayOfWeek)
}

interface HabitScheduleRepository : JpaRepository<HabitSchedule, Long> {
    fun findAllByHabitIdIn(habitIds: Collection<Long>): List<HabitSchedule>

    @Modifying(flushAutomatically = true)
    @Query("delete from HabitSchedule s where s.habitId = :habitId")
    fun deleteAllByHabitId(habitId: Long)
}
