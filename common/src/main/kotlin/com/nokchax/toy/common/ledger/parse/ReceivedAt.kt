package com.nokchax.toy.common.ledger.parse

import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

object ReceivedAt {
    private val FULL_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    private val SHORT_TIME = Regex("""(\d{1,2})[-/.](\d{1,2})\s+(\d{1,2}):(\d{2})""")

    /** "yyyy-MM-dd HH:mm" 또는 "MM-dd HH:mm" (올해, 미래면 작년). now 의 시간대로 읽는다. 못 읽으면 null */
    fun parse(text: String, now: ZonedDateTime): ZonedDateTime? {
        val trimmed = text.trim()
        return fullTime(trimmed, now) ?: shortTime(trimmed, now)
    }

    private fun fullTime(text: String, now: ZonedDateTime): ZonedDateTime? = try {
        LocalDateTime.parse(text, FULL_TIME).atZone(now.zone)
    } catch (_: DateTimeParseException) {
        null
    }

    private fun shortTime(text: String, now: ZonedDateTime): ZonedDateTime? {
        val (month, day, hour, minute) = SHORT_TIME.matchEntire(text)?.destructured ?: return null
        val thisYear = thisYear(now, month.toInt(), day.toInt(), hour.toInt(), minute.toInt()) ?: return null
        if (thisYear.isAfter(now)) return thisYear.minusYears(1)
        return thisYear
    }

    private fun thisYear(now: ZonedDateTime, month: Int, day: Int, hour: Int, minute: Int): ZonedDateTime? = try {
        ZonedDateTime.of(now.year, month, day, hour, minute, 0, 0, now.zone)
    } catch (_: DateTimeException) {
        null
    }
}
