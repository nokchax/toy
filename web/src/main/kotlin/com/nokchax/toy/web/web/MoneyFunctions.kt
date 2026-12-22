package com.nokchax.toy.web.web

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat

fun BigDecimal?.number(): String = this?.let { DecimalFormat("#,##0.##").format(it) } ?: "-"

fun BigDecimal.won(): String = "${number()}원"

fun BigDecimal.wholeWon(): Long = setScale(0, RoundingMode.HALF_UP).toLong()
