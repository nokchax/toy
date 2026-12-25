package com.nokchax.toy.common.habit

import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.toMonthDayText
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

data class ScheduleSlot(val days: Set<DayOfWeek>, val time: LocalTime)

object HabitScheduleText {
    fun startsSchedule(word: String): Boolean = STARTS_SCHEDULE.matches(word.trim())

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

    fun date(date: LocalDate): String = "${date.toMonthDayText()}(${dayName(date.dayOfWeek)})"

    /** 몇 분 전에 알릴지. 알리지 않으면 null */
    fun reminder(text: String): Int? {
        val option = text.replace(" ", "")
        if (option in NO_REMINDER) return null
        if (option in ON_TIME) return ON_TIME_MINUTES
        val minutes = minutesBefore(option) ?: botError("알림은 \"제시간\" · \"10분전\" · \"1시간전\" · \"없음\" 으로 줘라옹")
        if (minutes > MAX_REMIND_BEFORE) botError("알림은 하루 전까지만 된다옹")
        return minutes.toInt()
    }

    fun reminderText(minutes: Int?): String = when {
        minutes == null -> "알림 없음"
        minutes == ON_TIME_MINUTES -> "제시간 알림"
        minutes % 60 == 0 -> "${minutes / 60}시간 전 알림"
        minutes > 60 -> "${minutes / 60}시간 ${minutes % 60}분 전 알림"
        else -> "${minutes}분 전 알림"
    }

    private fun LocalTime.format(): String = "%02d:%02d".format(hour, minute)

    private fun minutesBefore(option: String): Long? {
        val (hours, minutes) = BEFORE.find(option)?.destructured ?: return null
        if (hours.isEmpty() && minutes.isEmpty()) return null
        return amount(hours) * 60 + amount(minutes)
    }

    /** 안 쓴 칸은 0, Int 를 넘는 수는 Int 최댓값 */
    private fun amount(digits: String): Long {
        if (digits.isEmpty()) return 0
        return (digits.toIntOrNull() ?: Int.MAX_VALUE).toLong()
    }

    private fun days(text: String): Set<DayOfWeek> = when (val days = text.trim()) {
        "", "매일" -> DayOfWeek.entries.toSet()
        "평일" -> WEEKDAYS
        "주말" -> WEEKEND
        else -> DAY_RANGE.findAll(days).flatMap { dayRange(it) }.toSet()
    }

    /** "월" 하나 또는 "월-금" */
    private fun dayRange(match: MatchResult): List<DayOfWeek> {
        val (first, last) = match.destructured
        val from = NAMES.indexOf(first)
        val to = if (last.isEmpty()) from else NAMES.indexOf(last)
        if (to < from) botError("요일 범위는 월요일부터 순서대로 줘라옹: ${match.value}")
        return (from..to).map { DayOfWeek.of(it + 1) }
    }

    private fun time(text: String): LocalTime {
        val numbers = NUMBER.findAll(text).map { it.value.toInt() }.toList()
        val hour = numbers[0]
        val minute = numbers.getOrElse(1) { 0 }
        if (hour > 23 || minute > 59) botError("시각이 이상하다옹: $text")
        return LocalTime.of(hour, minute)
    }

    const val USAGE = "일정은 \"08:00\"(매일) · \"월수금 19:00\" · \"평일 21:00 주말 10:00\" 처럼 줘라옹"
    const val MAX_REMIND_BEFORE = 24 * 60

    /** 제시간 알림. 알림을 따로 정하지 않은 습관의 기본값이다 */
    const val ON_TIME_MINUTES = 0

    private const val DAY = "[월화수목금토일]"
    private const val DAY_PART = "(?:$DAY(?:\\s*[-~]\\s*$DAY)?)"
    private const val DAYS = "(?:매일|평일|주말|$DAY_PART(?:[\\s,·]*$DAY_PART)*)"
    private const val TIME = "(?:\\d{1,2}:\\d{2}|\\d{1,2}시(?:\\s*\\d{1,2}분)?)"
    private val STARTS_SCHEDULE = Regex("^(?:$DAYS|$TIME)[,·]?$")
    private val SLOT = Regex("($DAYS)?\\s*($TIME)")
    private val DAY_RANGE = Regex("($DAY)(?:\\s*[-~]\\s*($DAY))?")
    private val NUMBER = Regex("\\d+")
    private val SEPARATORS = Regex("[\\s,·]+")

    private val NAMES = listOf("월", "화", "수", "목", "금", "토", "일")
    private val WEEKDAYS = DayOfWeek.entries.take(5).toSet()
    private val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

    private val NO_REMINDER = listOf("없음", "끔", "안함", "off", "none")
    private val ON_TIME = listOf("제시간", "정각", "바로", "on", "0")
    private val BEFORE = Regex("^(?:(\\d+)시간)?(?:(\\d+)분)?전?$")
}
