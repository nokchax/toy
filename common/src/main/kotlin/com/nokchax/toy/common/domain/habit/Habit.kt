package com.nokchax.toy.common.domain.habit

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import java.time.LocalDate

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

interface HabitRepository : JpaRepository<Habit, Long> {
    fun findAllByChatIdOrderById(chatId: Long): List<Habit>

    fun findByChatIdAndName(chatId: Long, name: String): Habit?

    @Query("select distinct h.chatId from Habit h")
    fun findChatIds(): List<Long>
}
