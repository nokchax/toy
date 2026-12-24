package com.nokchax.toy.common.function

import com.nokchax.toy.common.exception.botError
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.format.DateTimeParseException
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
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

fun String.toYearMonth(): YearMonth = trim().toYearMonthOrNull() ?: botError("달은 yyyy-MM 으로 줘라옹: $this")

/** 그 날이 든 주의 월요일 */
fun LocalDate.monday(): LocalDate = with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

/** 이 날부터 [last] 까지 하루씩. [last] 가 앞이면 비어 있다 */
fun LocalDate.daysUntil(last: LocalDate): List<LocalDate> = generateSequence(this) { it.plusDays(1) }.takeWhile { !it.isAfter(last) }.toList()

/** 이번 달이면 오늘까지, 다른 달이면 그 달의 모든 날 */
fun YearMonth.elapsedDays(today: LocalDate): Int = if (this == YearMonth.from(today)) today.dayOfMonth else lengthOfMonth()

/** 2026년 12월 */
fun YearMonth.toKoreanText(): String = "${year}년 ${monthValue}월"

/** 12월 25일 금요일 */
fun LocalDate.toKoreanText(): String = "${monthValue}월 ${dayOfMonth}일 ${dayOfWeek.getDisplayName(TextStyle.FULL, Locale.KOREAN)}"

/** 12/25 */
fun LocalDate.toMonthDayText(): String = "$monthValue/$dayOfMonth"
