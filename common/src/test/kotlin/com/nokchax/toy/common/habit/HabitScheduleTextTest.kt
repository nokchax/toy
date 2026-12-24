package com.nokchax.toy.common.habit

import com.nokchax.toy.common.exception.BotException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.THURSDAY
import java.time.DayOfWeek.TUESDAY
import java.time.DayOfWeek.WEDNESDAY
import java.time.LocalTime

class HabitScheduleTextTest {
    private fun byDay(text: String) = HabitScheduleText.parse(text).flatMap { s -> s.days.map { it to s.time } }.toMap()

    @Test
    fun `요일을 안 주면 매일, 묶음 · 범위 · 평일 · 주말을 읽는다`() {
        assertThat(byDay("08:00")).hasSize(7).containsEntry(SUNDAY, LocalTime.of(8, 0))
        assertThat(byDay("월수금 19:00").keys).containsExactlyInAnyOrder(MONDAY, WEDNESDAY, FRIDAY)
        assertThat(byDay("월-금 7:30, 토,일 9시")).containsEntry(TUESDAY, LocalTime.of(7, 30)).containsEntry(SATURDAY, LocalTime.of(9, 0)).hasSize(7)
        assertThat(byDay("평일 21:00 주말 10시30분")).containsEntry(THURSDAY, LocalTime.of(21, 0)).containsEntry(SUNDAY, LocalTime.of(10, 30))
    }

    @Test
    fun `모르는 글 · 겹치는 요일 · 이상한 시각은 거절한다`() {
        assertThatThrownBy { HabitScheduleText.parse("아침에") }.isInstanceOf(BotException::class.java)
        assertThatThrownBy { HabitScheduleText.parse("월수금 19:00 그리고") }.hasMessageContaining("[그리고]")
        assertThatThrownBy { HabitScheduleText.parse("월수 19:00 수 20:00") }.hasMessageContaining("같은 요일")
        assertThatThrownBy { HabitScheduleText.parse("25:00") }.hasMessageContaining("시각")
    }

    @Test
    fun `같은 시각끼리 묶어 쓴다`() {
        val schedule = byDay("월수금 19:00 토 10:00")
        assertThat(HabitScheduleText.format(schedule)).isEqualTo("월수금 19:00 · 토 10:00")
        assertThat(HabitScheduleText.format(byDay("평일 21:00"))).isEqualTo("평일 21:00")
        assertThat(HabitScheduleText.format(byDay("7:05"))).isEqualTo("매일 07:05")
    }

    @Test
    fun `알림 글`() {
        assertThat(HabitScheduleText.reminder("제시간")).isZero()
        assertThat(listOf("월수금", "평일", "19:00", "7시", "월-금", "토,")).allMatch { HabitScheduleText.startsSchedule(it) }
        assertThat(listOf("아침", "운동", "월요", "수영", "알림")).noneMatch { HabitScheduleText.startsSchedule(it) }
        assertThat(HabitScheduleText.reminder("10분전")).isEqualTo(10)
        assertThat(HabitScheduleText.reminder("1시간 30분 전")).isEqualTo(90)
        assertThat(HabitScheduleText.reminder("없음")).isNull()
        assertThatThrownBy { HabitScheduleText.reminder("조금 전") }.isInstanceOf(BotException::class.java)
        assertThat(HabitScheduleText.reminderText(90)).isEqualTo("1시간 30분 전 알림")
    }

    @Test
    fun `알림은 하루 전까지만 되고, 아무리 큰 수라도 다른 시각으로 바꾸지 않고 거절한다`() {
        assertThat(HabitScheduleText.reminder("24시간전")).isEqualTo(24 * 60)

        val tooEarly = listOf("1441분전", "99999999999분전", "99999999999시간전", "1시간99999999999분전", "71582789시간전")
        assertThat(tooEarly).allSatisfy { text ->
            assertThatThrownBy { HabitScheduleText.reminder(text) }.isInstanceOf(BotException::class.java).hasMessage("알림은 하루 전까지만 된다옹")
        }
    }
}
