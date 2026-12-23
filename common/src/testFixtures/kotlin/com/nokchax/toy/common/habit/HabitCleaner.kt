package com.nokchax.toy.common.habit

import com.nokchax.toy.common.domain.habit.HabitCheckRepository
import com.nokchax.toy.common.domain.habit.HabitPauseRepository
import com.nokchax.toy.common.domain.habit.HabitRecapRepository
import com.nokchax.toy.common.domain.habit.HabitRepository
import com.nokchax.toy.common.domain.habit.HabitScheduleRepository
import org.springframework.stereotype.Component

/** 테스트가 남긴 습관과 그 기록을 비운다 */
@Component
class HabitCleaner(
    checkRepository: HabitCheckRepository,
    pauseRepository: HabitPauseRepository,
    recapRepository: HabitRecapRepository,
    scheduleRepository: HabitScheduleRepository,
    habitRepository: HabitRepository,
) {
    private val repositories = listOf(checkRepository, pauseRepository, recapRepository, scheduleRepository, habitRepository)

    fun clear() = repositories.forEach { it.deleteAll() }
}
