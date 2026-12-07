package com.nokchax.toy.common.habit

import com.nokchax.toy.common.exception.botError
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/** 요일 묶음 하나의 시각 ("월수금 19:00") */
data class ScheduleSlot(val days: Set<DayOfWeek>, val time: LocalTime)

/**
 * 습관 일정 글 ↔ 요일별 시각. 봇 명령 · MCP · 웹이 같은 글을 쓴다.
 * - "08:00" (요일 없으면 매일), "월수금 19:00", "평일 21:00 주말 10:00", "월-금 7:30, 토,일 9시"
 * - 시각: 19:00 · 7:30 · 19시 · 7시30분
 * 알림 글: "제시간" (기본) · "10분전" · "1시간전" · "1시간 30분 전" · "없음"
 */
object HabitScheduleText {
    private const val DAY = "[월화수목금토일]"
    private const val DAY_PART = "(?:$DAY(?:\\s*[-~]\\s*$DAY)?)"
    private const val DAYS = "(?:매일|평일|주말|$DAY_PART(?:[\\s,·]*$DAY_PART)*)"
    private const val TIME = "(?:\\d{1,2}:\\d{2}|\\d{1,2}시(?:\\s*\\d{1,2}분)?)"
    private val SLOT = Regex("($DAYS)?\\s*($TIME)")
    private val SEPARATORS = Regex("[\\s,·]+")
    private val NAMES = listOf("월", "화", "수", "목", "금", "토", "일")
    private val WEEKDAYS = DayOfWeek.entries.take(5).toSet()
    private val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

    const val USAGE = "일정은 \"08:00\"(매일) · \"월수금 19:00\" · \"평일 21:00 주말 10:00\" 처럼 줘라옹"

    /** 일정 글의 첫 칸이 될 수 있는 낱말인지 ("월수금" · "평일" · "19:00" · "7시"). 봇 명령에서 따옴표 없는 이름과 일정을 가른다 */
    fun startsSchedule(word: String): Boolean = Regex("^(?:$DAYS|$TIME)[,·]?$").matches(word.trim())

    fun parse(text: String): List<ScheduleSlot> {
        val matches = SLOT.findAll(text).toList()
        if (matches.isEmpty()) botError(USAGE)
        val leftover = SLOT.replace(text, " ").replace(SEPARATORS, "")
        if (leftover.isNotEmpty()) botError("일정에서 [$leftover] 를 모르겠다옹. $USAGE")

        val slots = matches.map { ScheduleSlot(days(it.groupValues[1]), time(it.groupValues[2])) }
        val all = slots.flatMap { it.days }
        if (all.size != all.toSet().size) botError("같은 요일이 두 번 들어갔다옹 (요일마다 시각 하나): $text")
        return slots
    }

    /** 요일별 시각을 같은 시각끼리 묶어 "월수금 19:00 · 토 10:00" (월요일부터) */
    fun format(byDay: Map<DayOfWeek, LocalTime>): String = byDay.entries.groupBy({ it.value }, { it.key })
        .entries.sortedBy { (_, days) -> days.min() }
        .joinToString(" · ") { (time, days) -> "${daysText(days.toSet())} ${time.format()}" }

    fun daysText(days: Set<DayOfWeek>): String = when (days) {
        DayOfWeek.entries.toSet() -> "매일"
        WEEKDAYS -> "평일"
        WEEKEND -> "주말"
        else -> days.sorted().joinToString("") { NAMES[it.value - 1] }
    }

    fun dayName(day: DayOfWeek): String = NAMES[day.value - 1]

    /** "12/5(금)" */
    fun date(date: LocalDate): String = "${date.monthValue}/${date.dayOfMonth}(${dayName(date.dayOfWeek)})"

    private fun LocalTime.format(): String = "%02d:%02d".format(hour, minute)

    /** null = 알리지 않음, 0 = 제시간 */
    fun reminder(text: String): Int? {
        val t = text.replace(" ", "")
        if (t in listOf("없음", "끔", "안함", "off", "none")) return null
        if (t in listOf("제시간", "정각", "바로", "on", "0")) return 0
        val m = Regex("^(?:(\\d+)시간)?(?:(\\d+)분)?전?$").find(t)?.takeIf { it.groupValues[1].isNotEmpty() || it.groupValues[2].isNotEmpty() }
            ?: botError("알림은 \"제시간\" · \"10분전\" · \"1시간전\" · \"없음\" 으로 줘라옹")
        val minutes = (m.groupValues[1].toIntOrNull() ?: 0) * 60 + (m.groupValues[2].toIntOrNull() ?: 0)
        if (minutes > MAX_REMIND_BEFORE) botError("알림은 하루 전까지만 된다옹")
        return minutes
    }

    fun reminderText(minutes: Int?): String = when {
        minutes == null -> "알림 없음"
        minutes == 0 -> "제시간 알림"
        minutes % 60 == 0 -> "${minutes / 60}시간 전 알림"
        minutes > 60 -> "${minutes / 60}시간 ${minutes % 60}분 전 알림"
        else -> "${minutes}분 전 알림"
    }

    const val MAX_REMIND_BEFORE = 24 * 60

    private fun days(text: String): Set<DayOfWeek> {
        val t = text.trim()
        return when {
            t.isEmpty() || t == "매일" -> DayOfWeek.entries.toSet()

            t == "평일" -> WEEKDAYS

            t == "주말" -> WEEKEND

            else -> Regex("($DAY)(?:\\s*[-~]\\s*($DAY))?").findAll(t).flatMap { m ->
                val from = NAMES.indexOf(m.groupValues[1])
                val to = m.groupValues[2].takeIf { it.isNotEmpty() }?.let { NAMES.indexOf(it) } ?: from
                if (to < from) botError("요일 범위는 월요일부터 순서대로 줘라옹: ${m.value}")
                (from..to).map { DayOfWeek.of(it + 1) }
            }.toSet()
        }
    }

    private fun time(text: String): LocalTime {
        val numbers = Regex("\\d+").findAll(text).map { it.value.toInt() }.toList()
        val hour = numbers[0]
        val minute = numbers.getOrElse(1) { 0 }
        if (hour > 23 || minute > 59) botError("시각이 이상하다옹: $text")
        return LocalTime.of(hour, minute)
    }
}
