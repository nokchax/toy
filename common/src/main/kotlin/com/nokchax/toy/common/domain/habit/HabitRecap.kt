package com.nokchax.toy.common.domain.habit

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import java.time.LocalDate

@Entity
@Table(name = "habit_recaps")
class HabitRecap(
    @Column(nullable = false)
    val chatId: Long,

    @Column(nullable = false)
    val recapOn: LocalDate,
) : BaseEntity()

interface HabitRecapRepository : JpaRepository<HabitRecap, Long> {
    fun existsByChatIdAndRecapOn(chatId: Long, recapOn: LocalDate): Boolean
}
