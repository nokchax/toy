package com.nokchax.toy.common.domain.habit

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.LocalDate

@Entity
@Table(name = "habit_pauses")
class HabitPause(
    @Column(nullable = false)
    val habitId: Long,

    @Column(nullable = false)
    val pausedOn: LocalDate,
) : BaseEntity() {

    var resumedOn: LocalDate? = null
        protected set

    val open: Boolean get() = resumedOn == null

    fun covers(date: LocalDate): Boolean = !date.isBefore(pausedOn) && resumedOn?.let { date.isBefore(it) } != false

    fun resume(on: LocalDate) {
        resumedOn = on
    }
}

interface HabitPauseRepository : JpaRepository<HabitPause, Long> {
    fun findAllByHabitIdInOrderByPausedOn(habitIds: Collection<Long>): List<HabitPause>

    @Modifying(flushAutomatically = true)
    @Query("delete from HabitPause p where p.habitId = :habitId")
    fun deleteAllByHabitId(habitId: Long)
}
