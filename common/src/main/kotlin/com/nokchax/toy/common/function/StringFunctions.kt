package com.nokchax.toy.common.function

import com.nokchax.toy.common.exception.botError
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeParseException

fun String.sha256(): String = MessageDigest.getInstance("SHA-256")
    .digest(toByteArray())
    .joinToString("") { "%02x".format(it) }

fun String.ellipsis(max: Int): String = if (length <= max) this else take(max - 1) + "…"

/** "2026-12-24" (앞뒤 공백 무시). 날짜가 아니면 사용자 오류 */
fun String.toIsoDate(): LocalDate = try {
    LocalDate.parse(trim())
} catch (_: DateTimeParseException) {
    botError("날짜는 yyyy-MM-dd 로 줘라옹: $this")
}
