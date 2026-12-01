package com.nokchax.toy.bot.calendar

import com.nokchax.toy.common.exception.botError
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeParseException

/**
 * /cal 명령의 날짜 · 시각 글을 CalendarService 가 받는 글(yyyy-MM-dd, yyyy-MM-ddTHH:mm)로 바꾼다.
 * - 날짜: 오늘 · 내일 · 모레 (today · tomorrow), 2026-12-24, 12/24 (올해. 등록 · 옮기기에서 지난 날짜면 내년)
 * - 기간: 12/24~12/26 (하루 종일 여러 날)
 * - 시각: 15:00, 15:00-16:30 (또는 ~), 15시, 15시30분
 */
object CalendarArgs {
    private val MONTH_DAY = Regex("""^(\d{1,2})/(\d{1,2})$""")
    private val TIME = Regex("""(\d{1,2})(?::(\d{2})|시(?:(\d{1,2})분)?)""")
    private val TIME_RANGE = Regex("""^${TIME.pattern}(?:[-~]${TIME.pattern})?$""")

    /** 날짜 하나. 날짜가 아니면 null */
    fun date(text: String, today: LocalDate, future: Boolean): LocalDate? = when (text.lowercase()) {
        "오늘", "today" -> today

        "내일", "tomorrow" -> today.plusDays(1)

        "모레" -> today.plusDays(2)

        else -> MONTH_DAY.matchEntire(text)?.let { m ->
            val date = runCatching { LocalDate.of(today.year, m.groupValues[1].toInt(), m.groupValues[2].toInt()) }.getOrNull() ?: botError("없는 날짜다옹: $text")
            if (future && date.isBefore(today)) date.plusYears(1) else date
        } ?: try {
            LocalDate.parse(text)
        } catch (_: DateTimeParseException) {
            null
        }
    }

    /** "12/24" 또는 "12/24~12/26". 날짜가 아니면 null */
    fun dates(text: String, today: LocalDate, future: Boolean): Pair<LocalDate, LocalDate>? {
        val parts = text.split('~')
        if (parts.size > 2) return null
        val start = date(parts[0], today, future) ?: return null
        val end = parts.getOrNull(1)?.let { date(it, today, future) ?: return null } ?: start
        // 12/30~1/2 처럼 해를 넘기면 끝을 내년으로
        return start to if (end.isBefore(start) && parts.getOrNull(1)?.contains('/') == true) end.plusYears(1) else end
    }

    /** "15:00" 또는 "15:00-16:30". 시각이 아니면 null */
    fun times(text: String): Pair<LocalTime, LocalTime?>? {
        val m = TIME_RANGE.matchEntire(text) ?: return null
        val g = m.groupValues
        fun time(hour: String, colonMinute: String, koreanMinute: String): LocalTime {
            val h = hour.toInt()
            val minute = colonMinute.ifEmpty { koreanMinute }.ifEmpty { "0" }.toInt()
            if (h > 23 || minute > 59) botError("없는 시각이다옹: $text")
            return LocalTime.of(h, minute)
        }
        return time(g[1], g[2], g[3]) to g[4].takeIf { it.isNotEmpty() }?.let { time(it, g[5], g[6]) }
    }

    /** CalendarService 에 넘길 시작 · 끝 (끝이 null 이면 서비스 기본값: 1시간 · 그날 하루) */
    data class When(val start: String, val end: String?, val timed: Boolean)

    /**
     * args 앞에서 날짜(기간)와 시각을 읽는다. 읽은 글 수도 돌려준다.
     * 끝 시각이 시작보다 이르면 다음 날로 본다 (23:00-01:00).
     */
    fun whenOf(args: List<String>, today: LocalDate, usage: String): Pair<When, Int> {
        val (startDate, endDate) = args.getOrNull(0)?.let { dates(it, today, future = true) } ?: botError(usage)
        val times = args.getOrNull(1)?.let { times(it) }
        if (times == null) return When(startDate.toString(), endDate.toString(), timed = false) to 1
        if (endDate != startDate) botError("여러 날 일정에는 시각을 줄 수 없다옹 (하루 종일로 등록된다옹)")
        val (startTime, endTime) = times
        val end = endTime?.let { if (it.isAfter(startTime)) startDate.atTime(it) else startDate.plusDays(1).atTime(it) }
        return When("${startDate}T$startTime", end?.toString(), timed = true) to 2
    }
}
