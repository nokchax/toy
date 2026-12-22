package com.nokchax.toy.common.domain.habit

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

@Entity
@Table(name = "habits")
class Habit(
    @Column(nullable = false)
    val chatId: Long,

    name: String,

    remindBeforeMinutes: Int?,

    @Column(nullable = false)
    val startsOn: LocalDate,
) : BaseEntity() {

    @Column(nullable = false, length = NAME_LENGTH)
    var name: String = name
        protected set

    var remindBeforeMinutes: Int? = remindBeforeMinutes
        protected set

    fun rename(name: String) {
        this.name = name
    }

    fun started(on: LocalDate): Boolean = !on.isBefore(startsOn)

    fun changeReminder(minutes: Int?) {
        remindBeforeMinutes = minutes
    }

    companion object {
        const val NAME_LENGTH = 32
    }
}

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

enum class HabitCheckStatus {
    PENDING,
    DONE,
    SKIPPED,
}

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

@Entity
@Table(name = "habit_recaps")
class HabitRecap(
    @Column(nullable = false)
    val chatId: Long,

    @Column(nullable = false)
    val recapOn: LocalDate,
) : BaseEntity()
