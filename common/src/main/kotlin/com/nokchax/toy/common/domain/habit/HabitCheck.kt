package com.nokchax.toy.common.domain.habit

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.LocalDate
import java.time.ZonedDateTime

@Entity
@Table(name = "habit_checks")
class HabitCheck(
    @Column(nullable = false)
    val habitId: Long,

    @Column(nullable = false)
    val dueOn: LocalDate,
) : BaseEntity() {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    var status: HabitCheckStatus = HabitCheckStatus.PENDING
        protected set

    var doneAt: ZonedDateTime? = null
        protected set

    var doneOn: LocalDate? = null
        protected set

    @Column(length = COMMENT_LENGTH)
    var comment: String? = null
        protected set

    var remindedAt: ZonedDateTime? = null
        protected set

    var reminderMessageId: Int? = null
        protected set

    val closed: Boolean get() = status != HabitCheckStatus.PENDING

    fun done(at: ZonedDateTime, on: LocalDate) {
        status = HabitCheckStatus.DONE
        doneAt = at
        doneOn = on
    }

    fun skip(at: ZonedDateTime, on: LocalDate) {
        status = HabitCheckStatus.SKIPPED
        doneAt = at
        doneOn = on
    }

    fun reopen() {
        status = HabitCheckStatus.PENDING
        doneAt = null
        doneOn = null
    }

    fun comment(text: String?) {
        comment = text
    }

    fun reminded(at: ZonedDateTime, messageId: Int) {
        remindedAt = at
        reminderMessageId = messageId
    }

    companion object {
        const val COMMENT_LENGTH = 500
    }
}

enum class HabitCheckStatus {
    PENDING,
    DONE,
    SKIPPED,
}

interface HabitCheckRepository : JpaRepository<HabitCheck, Long> {
    fun findByHabitIdAndDueOn(habitId: Long, dueOn: LocalDate): HabitCheck?

    fun findAllByHabitIdInAndDueOnBetween(habitIds: Collection<Long>, from: LocalDate, to: LocalDate): List<HabitCheck>

    fun findByReminderMessageId(reminderMessageId: Int): HabitCheck?

    @Modifying(flushAutomatically = true)
    @Query("delete from HabitCheck c where c.habitId = :habitId")
    fun deleteAllByHabitId(habitId: Long)
}
