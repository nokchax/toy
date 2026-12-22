package com.nokchax.toy.web.web

import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.habit.HabitView
import com.nokchax.toy.common.habit.ScheduleSlot
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.util.LinkedMultiValueMap
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

class HabitFormTest {
    private fun submitted(vararg params: Pair<String, String>) = HabitForm.from(null, LinkedMultiValueMap<String, String>().apply { params.forEach { (key, value) -> add(key, value) } })

    private fun habit(times: Map<String, String>, daily: Boolean = false, reminder: Int? = 0) = HabitView(3, "약", "", times, daily, reminder, "", LocalDate.of(2026, 12, 1), null)

    @Test
    fun `같은 시각이면 고른 요일을, 안 고르면 매일을 한 묶음으로 만든다`() {
        assertThat(submitted("mode" to "same", "days" to "MONDAY", "days" to "이상함", "days" to "FRIDAY", "time" to " 08:00 ").slots())
            .containsExactly(ScheduleSlot(setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), LocalTime.of(8, 0)))
        assertThat(submitted("time" to "08:00").slots()).containsExactly(ScheduleSlot(DayOfWeek.entries.toSet(), LocalTime.of(8, 0)))
    }

    @Test
    fun `요일마다 다른 시각이면 시각이 같은 요일끼리 묶고 빈 요일은 뺀다`() {
        val form = submitted("mode" to "each", "time_MONDAY" to "08:00", "time_TUESDAY" to " ", "time_SATURDAY" to "10:00", "time_SUNDAY" to "08:00")

        assertThat(form.slots()).containsExactly(
            ScheduleSlot(setOf(DayOfWeek.MONDAY, DayOfWeek.SUNDAY), LocalTime.of(8, 0)),
            ScheduleSlot(setOf(DayOfWeek.SATURDAY), LocalTime.of(10, 0)),
        )
    }

    @Test
    fun `시각이 없거나 틀리면 이유를 알린다`() {
        assertThatThrownBy { submitted("mode" to "each").slots() }.isInstanceOf(BotException::class.java).hasMessage("요일마다 시각을 하나 이상 넣어 주세요")
        assertThatThrownBy { submitted("mode" to "same").slots() }.isInstanceOf(BotException::class.java).hasMessage("시각을 넣어 주세요")
        assertThatThrownBy { submitted("time" to "8시").slots() }.isInstanceOf(BotException::class.java).hasMessage("시각은 HH:mm 으로 넣어 주세요: 8시")
    }

    @Test
    fun `알림은 none 이면 없음, 숫자가 아니면 제시간`() {
        assertThat(submitted("reminder" to "none").reminderMinutes()).isNull()
        assertThat(submitted("reminder" to "10").reminderMinutes()).isEqualTo(10)
        assertThat(submitted("reminder" to "열").reminder).isEqualTo("0")
        assertThat(submitted().reminderMinutes()).isEqualTo(0)
        assertThat(ReminderOption.options("45").map { it.value }).containsExactly("0", "5", "10", "30", "60", "none", "45")
        assertThat(ReminderOption.options("none").last()).isEqualTo(ReminderOption("none", "알림 없음"))
    }

    @Test
    fun `저장한 습관을 수정 폼으로 되돌린다`() {
        val same = HabitForm.of(habit(mapOf("MONDAY" to "08:00", "FRIDAY" to "08:00"), reminder = null))
        assertThat(same).extracting("id", "mode.key", "days", "time", "reminder").containsExactly(3L, "same", setOf("MONDAY", "FRIDAY"), "08:00", "none")

        val daily = HabitForm.of(habit(DayOfWeek.entries.associate { it.name to "08:00" }, daily = true))
        assertThat(daily).extracting("mode.key", "days", "reminder").containsExactly("same", emptySet<String>(), "0")

        val each = HabitForm.of(habit(mapOf("MONDAY" to "08:00", "FRIDAY" to "09:00")))
        assertThat(each).extracting("mode.key", "time").containsExactly("each", "")
        assertThat(each.times).containsEntry("FRIDAY", "09:00")

        assertThat(HabitForm.empty()).isEqualTo(HabitForm(null, "", HabitFormMode.SAME, emptySet(), "", emptyMap(), "0"))
    }
}
