package com.nokchax.toy.common.calendar

import com.nokchax.toy.common.exception.botError
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

internal val CALENDAR_ZONE: ZoneId = ZoneId.of("Asia/Seoul")
internal val SHOWN_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/** 구글은 초까지 있어야 받는다 (OffsetDateTime.toString 은 0초를 뺀다) */
private val RFC3339: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")

/** 일정의 시작과 끝. 하루 종일이면 끝 날짜를 포함한다 (구글은 다음 날로 적는다) */
internal data class EventPeriod(val start: EventTime, val end: EventTime) {
    /** 하루 종일 일정의 시작과 끝 사이 날수 */
    val days: Long? get() = if (start is EventTime.Day && end is EventTime.Day) ChronoUnit.DAYS.between(start.date, end.date) else null

    /** 시각 일정의 길이 */
    val length: Duration? get() = if (start is EventTime.At && end is EventTime.At) Duration.between(start.time, end.time) else null

    fun googleStart(): GoogleEventTime = start.toGoogle()

    fun googleEnd(): GoogleEventTime = end.toGoogleEnd()

    companion object {
        fun of(event: GoogleEvent) = EventPeriod(EventTime.of(event.start), EventTime.ofEnd(event.end))
    }
}

/** 일정의 날짜(하루 종일) 또는 시각 */
internal sealed interface EventTime {
    fun shown(): String

    /** 이때 시작하는 기간. [end] 가 없으면 [old] 의 길이를 지키고, 그것도 없으면 기본 길이(하루 · 1시간)로 한다 */
    fun until(end: EventTime?, old: EventPeriod? = null): EventPeriod

    fun toGoogle(): GoogleEventTime

    fun toGoogleEnd(): GoogleEventTime

    data class Day(val date: LocalDate) : EventTime {
        override fun shown() = date.toString()

        override fun until(end: EventTime?, old: EventPeriod?): EventPeriod {
            val last = when (end) {
                is Day -> end.date
                is At -> botError("시작이 하루 종일이면 끝도 날짜(yyyy-MM-dd)로 줘라옹")
                null -> date.plusDays(old?.days ?: 0)
            }
            if (last.isBefore(date)) botError("끝 날짜($last)가 시작 날짜($date)보다 앞이다옹")
            return EventPeriod(this, Day(last))
        }

        override fun toGoogle() = GoogleEventTime(date = date.toString())

        override fun toGoogleEnd() = Day(date.plusDays(1)).toGoogle()
    }

    data class At(val time: LocalDateTime) : EventTime {
        override fun shown(): String = time.format(SHOWN_TIME)

        override fun until(end: EventTime?, old: EventPeriod?): EventPeriod {
            val endsAt = when (end) {
                is At -> end
                is Day -> botError("시작이 시각이면 끝도 시각(yyyy-MM-ddTHH:mm)으로 줘라옹")
                null -> At(time.plus(old?.length ?: DEFAULT_LENGTH))
            }
            if (!endsAt.time.isAfter(time)) botError("끝 시각(${endsAt.shown()})이 시작 시각(${shown()})보다 뒤여야 한다옹")
            return EventPeriod(this, endsAt)
        }

        override fun toGoogle() = GoogleEventTime(dateTime = time.atZone(CALENDAR_ZONE).format(RFC3339), timeZone = CALENDAR_ZONE.id)

        override fun toGoogleEnd() = toGoogle()
    }

    companion object {
        private val DEFAULT_LENGTH: Duration = Duration.ofHours(1)
        private const val DATE_LENGTH = 10

        fun parse(text: String): EventTime {
            val trimmed = text.trim()
            return try {
                if (trimmed.length == DATE_LENGTH) Day(LocalDate.parse(trimmed)) else At(LocalDateTime.parse(trimmed.replace(' ', 'T')))
            } catch (_: DateTimeParseException) {
                botError("시각은 yyyy-MM-ddTHH:mm (하루 종일은 yyyy-MM-dd) 로 줘라옹: $text")
            }
        }

        fun of(time: GoogleEventTime?): EventTime = when {
            time?.dateTime != null -> At(OffsetDateTime.parse(time.dateTime).atZoneSameInstant(CALENDAR_ZONE).toLocalDateTime())
            time?.date != null -> Day(LocalDate.parse(time.date))
            else -> botError("일정 시각을 읽지 못했다옹")
        }

        fun ofEnd(time: GoogleEventTime?): EventTime = when (val end = of(time)) {
            is Day -> Day(end.date.minusDays(1))
            is At -> end
        }
    }
}
