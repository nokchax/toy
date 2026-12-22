package com.nokchax.toy.common.habit

import com.nokchax.toy.common.domain.habit.HabitCheck
import com.nokchax.toy.common.domain.habit.HabitCheckRepository
import com.nokchax.toy.common.function.monday
import org.springframework.stereotype.Component
import java.time.LocalDate

/** 습관의 날마다 기록을 찾고, 없으면 만든다 */
@Component
class HabitCheckStore(
    private val checkRepository: HabitCheckRepository,
) {
    fun findOrCreate(habitId: Long, dueOn: LocalDate): HabitCheck = checkRepository.findByHabitIdAndDueOn(habitId, dueOn) ?: checkRepository.save(HabitCheck(habitId, dueOn))

    /** (습관 id, 할 날) → 기록 */
    fun between(plans: List<HabitPlan>, from: LocalDate, to: LocalDate): Map<Pair<Long, LocalDate>, HabitCheck> {
        if (plans.isEmpty()) return emptyMap()
        return checkRepository.findAllByHabitIdInAndDueOnBetween(plans.map { it.habit.id }, from, to).associateBy { it.habitId to it.dueOn }
    }

    /** [on] 에 남긴 완료 · 쉼. 그 주에 놓친 날을 채운 것도 채운 날의 기록이다 */
    fun closedOn(habitId: Long, on: LocalDate): HabitCheck? = checkRepository.findAllByHabitIdInAndDueOnBetween(listOf(habitId), on.monday(), on)
        .filter { it.closed && (it.doneOn ?: it.dueOn) == on }
        .maxByOrNull { it.doneAt ?: it.updatedAt }
}
