package com.nokchax.toy.web.web

import com.nokchax.toy.common.habit.HabitDay
import com.nokchax.toy.common.habit.HabitDayStatus
import com.nokchax.toy.common.habit.HabitHistory
import com.nokchax.toy.common.habit.HabitView
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZonedDateTime

class HabitCardTest {
    private val monday = LocalDate.of(2026, 11, 30)

    private fun day(status: HabitDayStatus, date: LocalDate = monday, doneOn: LocalDate? = null, doneAt: ZonedDateTime? = null, comment: String? = null) = HabitDay(date, status, doneOn, doneAt, comment)

    private fun card(days: List<HabitDay>, pausedOn: LocalDate? = null, rate: Int? = 80, today: LocalDate = monday): HabitCard {
        val habit = HabitView(1, "약", "매일 08:00", emptyMap(), true, 0, "제시간 알림", monday, pausedOn)
        return HabitCard.of(HabitHistory(habit, days, 1, 1, rate, 2, 3), today)
    }

    @Test
    fun `잔디 칸은 상태마다 색과 설명이 다르다`() {
        val doneAt = ZonedDateTime.parse("2026-11-30T08:05:00+09:00[Asia/Seoul]")

        assertThat(HabitDayStatus.entries.map { GrassCell.of(day(it, doneOn = monday.plusDays(1), doneAt = doneAt)) }).containsExactly(
            GrassCell("g-off", "11/30(월) · 하는 날 아님"),
            GrassCell("g-done", "11/30(월) · 완료 08:05"),
            GrassCell("g-made", "11/30(월) · 12/1 에 채움"),
            GrassCell("g-skip", "11/30(월) · 쉼"),
            GrassCell("g-pause", "11/30(월) · 쉬는 기간"),
            GrassCell("g-miss", "11/30(월) · 못함"),
            GrassCell("g-today", "11/30(월) · 오늘, 아직"),
            GrassCell("g-next", "11/30(월) · 앞으로"),
        )
        assertThat(GrassCell.of(day(HabitDayStatus.DONE, comment = "물이랑")).info).isEqualTo("11/30(월) · 완료 · 물이랑")
    }

    @Test
    fun `오늘 상태를 말로 보이고, 쉬는 중이 먼저다`() {
        fun text(status: HabitDayStatus) = card(listOf(day(status))).todayText

        assertThat(HabitDayStatus.entries.associateWith { text(it) }).isEqualTo(
            mapOf(
                HabitDayStatus.OFF to "오늘은 쉬는 날",
                HabitDayStatus.DONE to "오늘 완료",
                HabitDayStatus.MADE_UP to "오늘 완료",
                HabitDayStatus.SKIPPED to "오늘은 쉼",
                HabitDayStatus.PAUSED to "오늘은 쉬는 날",
                HabitDayStatus.MISSED to "오늘은 쉬는 날",
                HabitDayStatus.PENDING to "오늘 할 차례",
                HabitDayStatus.UPCOMING to "오늘은 쉬는 날",
            ),
        )
        val paused = card(listOf(day(HabitDayStatus.DONE)), pausedOn = monday)
        assertThat(paused).extracting("todayText", "paused").containsExactly("쉬는 중", "11/30(월) 부터 쉬는 중")
        assertThat(card(emptyList(), rate = null)).extracting("today", "todayText", "rate").containsExactly(null, "오늘은 쉬는 날", "–")
    }

    @Test
    fun `일주일씩 끊고, 달이 바뀌는 주에만 달 이름을 단다`() {
        val days = (0L until 21).map { day(HabitDayStatus.OFF, monday.plusDays(it)) }

        val card = card(days)

        assertThat(card.weeks.map { it.size }).containsExactly(7, 7, 7)
        assertThat(card.monthLabels).containsExactly("11월", "12월", "")
    }
}
