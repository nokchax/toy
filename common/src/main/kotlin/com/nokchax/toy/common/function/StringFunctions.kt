package com.nokchax.toy.common.function

import java.security.MessageDigest

fun String.sha256(): String = MessageDigest.getInstance("SHA-256")
    .digest(toByteArray())
    .joinToString("") { "%02x".format(it) }

fun String.ellipsis(max: Int): String = if (length <= max) this else take(max - 1) + "…"

fun String?.trimToNull(): String? = this?.trim()?.ifEmpty { null }

/** 앞뒤 공백을 없애고, 사이 공백은 하나로 */
fun String.singleSpaced(): String = trim().replace(Regex("\\s+"), " ")

/** 아이콘 자리에 쓰는 첫 글자. 글자가 없으면 ? */
fun String.initial(): String = trim().take(1).ifEmpty { "?" }
