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

/** 습관 하나 ("운동"). 언제 하는지는 HabitSchedule, 했는지는 HabitCheck */
@Entity
@Table(name = "habits")
class Habit(
    @Column(nullable = false)
    val chatId: Long,

    name: String,

    /** 몇 분 전에 알릴지. 0 = 제시간, null = 알리지 않음 */
    remindBeforeMinutes: Int?,

    /** 이 날부터 센다 (등록한 날) */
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

/** 요일 하나의 시각 */
@Entity
@Table(name = "habit_schedules")
class HabitSchedule(
    @Column(nullable = false)
    val habitId: Long,

    /** 1 = 월요일 ... 7 = 일요일 */
    @Column(nullable = false)
    val dayOfWeek: Int,

    @Column(name = "time_of_day", nullable = false)
    val time: LocalTime,
) : BaseEntity() {
    val day: DayOfWeek get() = DayOfWeek.of(dayOfWeek)
}

enum class HabitCheckStatus {
    /** 알림만 갔다 */
    PENDING,
    DONE,

    /** 오늘은 쉼 (못한 것과 따로 본다) */
    SKIPPED,
}

/** 해야 하는 날 하나의 기록 */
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

    /** 실제로 한 날. dueOn 과 다르면 그 주 안에 채운 것 */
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

/** 저녁 정리 알림을 보낸 날 */
@Entity
@Table(name = "habit_recaps")
class HabitRecap(
    @Column(nullable = false)
    val chatId: Long,

    @Column(nullable = false)
    val recapOn: LocalDate,
) : BaseEntity()
