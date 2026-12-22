package com.nokchax.toy.bot.calendar

import com.nokchax.toy.common.exception.botError
import java.time.LocalDate
import java.time.LocalTime

object CalendarArgs {
    /** [used] 는 날짜 · 시각으로 읽은 인자 수 */
    data class When(val start: String, val end: String?, val timed: Boolean, val used: Int)

    fun whenOf(args: List<String>, today: LocalDate, usage: String): When {
        val (startDate, endDate) = args.getOrNull(0)?.let { dates(it, today, future = true) } ?: botError(usage)
        val (startTime, endTime) = args.getOrNull(1)?.let { times(it) }
            ?: return When(startDate.toString(), endDate.toString(), timed = false, used = 1)
        if (endDate != startDate) botError("여러 날 일정에는 시각을 줄 수 없다옹 (하루 종일로 등록된다옹)")
        val end = endTime?.let { if (it.isAfter(startTime)) startDate.atTime(it) else startDate.plusDays(1).atTime(it) }
        return When("${startDate}T$startTime", end?.toString(), timed = true, used = 2)
    }

    /** `날짜` 나 `날짜~날짜`. 날짜가 아니면 null */
    fun dates(text: String, today: LocalDate, future: Boolean): Pair<LocalDate, LocalDate>? {
        val parts = text.split('~')
        if (parts.size > 2) return null
        val start = date(parts[0], today, future) ?: return null
        val endText = parts.getOrNull(1) ?: return start to start
        val end = date(endText, today, future) ?: return null
        val endsNextYear = end.isBefore(start) && endText.contains('/')
        return start to if (endsNextYear) end.plusYears(1) else end
    }

    /** [future] 면 이미 지난 월/일은 내년으로 읽는다. 날짜가 아니면 null */
    fun date(text: String, today: LocalDate, future: Boolean): LocalDate? = when (text.lowercase()) {
        "오늘", "today" -> today
        "내일", "tomorrow" -> today.plusDays(1)
        "모레" -> today.plusDays(2)
        else -> monthDay(text, today, future) ?: runCatching { LocalDate.parse(text) }.getOrNull()
    }

    private fun monthDay(text: String, today: LocalDate, future: Boolean): LocalDate? {
        val (month, day) = MONTH_DAY.matchEntire(text)?.destructured ?: return null
        val date = runCatching { LocalDate.of(today.year, month.toInt(), day.toInt()) }.getOrNull() ?: botError("없는 날짜다옹: $text")
        return if (future && date.isBefore(today)) date.plusYears(1) else date
    }

    /** `시각` 이나 `시각-시각`. 시각이 아니면 null */
    fun times(text: String): Pair<LocalTime, LocalTime?>? {
        val (startHour, startMinute, startKoreanMinute, endHour, endMinute, endKoreanMinute) = TIME_RANGE.matchEntire(text)?.destructured ?: return null
        val start = time(startHour, startMinute + startKoreanMinute, text)
        val end = if (endHour.isEmpty()) null else time(endHour, endMinute + endKoreanMinute, text)
        return start to end
    }

    private fun time(hourText: String, minuteText: String, text: String): LocalTime {
        val hour = hourText.toInt()
        val minute = minuteText.ifEmpty { "0" }.toInt()
        if (hour > 23 || minute > 59) botError("없는 시각이다옹: $text")
        return LocalTime.of(hour, minute)
    }

    private val MONTH_DAY = Regex("""^(\d{1,2})/(\d{1,2})$""")

    /** 15:30 · 15시 · 15시30분 */
    private const val TIME = """(\d{1,2})(?::(\d{2})|시(?:(\d{1,2})분)?)"""
    private val TIME_RANGE = Regex("""^$TIME(?:[-~]$TIME)?$""")
}
