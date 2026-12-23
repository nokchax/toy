package com.nokchax.toy.web.web

import com.nokchax.toy.common.function.number
import java.math.BigDecimal
import java.math.RoundingMode

fun BigDecimal?.numberOrDash(): String = this?.number() ?: "-"

fun BigDecimal.wholeWon(): Long = setScale(0, RoundingMode.HALF_UP).toLong()
