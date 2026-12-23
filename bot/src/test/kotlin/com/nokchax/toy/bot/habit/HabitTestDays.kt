package com.nokchax.toy.bot.habit

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** 습관 테스트가 같이 쓰는 한 주. 월요일은 2026-11-30 */
val mon: LocalDate = LocalDate.of(2026, 11, 30)
val tue: LocalDate = mon.plusDays(1)
val wed: LocalDate = mon.plusDays(2)
val fri: LocalDate = mon.plusDays(4)

/** 그날 [time] (`HH:mm`, 한국 시간) */
fun at(date: LocalDate, time: String): ZonedDateTime = date.atTime(LocalTime.parse(time)).atZone(ZoneId.of("Asia/Seoul"))
