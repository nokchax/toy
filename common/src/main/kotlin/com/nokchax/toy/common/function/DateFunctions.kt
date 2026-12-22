package com.nokchax.toy.common.function

import com.nokchax.toy.common.exception.botError
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.format.DateTimeParseException
import java.time.format.TextStyle
import java.util.Locale

fun Clock.now(): ZonedDateTime = ZonedDateTime.now(this)

fun Clock.today(): LocalDate = LocalDate.now(this)

fun Clock.thisMonth(): YearMonth = YearMonth.now(this)

fun Clock.daysAgo(days: Long): ZonedDateTime = now().minusDays(days)

fun String.toIsoDate(): LocalDate = try {
    LocalDate.parse(trim())
} catch (_: DateTimeParseException) {
    botError("날짜는 yyyy-MM-dd 로 줘라옹: $this")
}

fun String.toYearMonthOrNull(): YearMonth? = runCatching { YearMonth.parse(this) }.getOrNull()

/** 2026년 12월 */
fun YearMonth.toKoreanText(): String = "${year}년 ${monthValue}월"

/** 12월 25일 금요일 */
fun LocalDate.toKoreanText(): String = "${monthValue}월 ${dayOfMonth}일 ${dayOfWeek.getDisplayName(TextStyle.FULL, Locale.KOREAN)}"
