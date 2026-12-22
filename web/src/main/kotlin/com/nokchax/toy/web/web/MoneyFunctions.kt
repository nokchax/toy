package com.nokchax.toy.web.web

import java.math.BigDecimal
import java.text.DecimalFormat

fun BigDecimal?.number(): String = this?.let { DecimalFormat("#,##0.##").format(it) } ?: "-"

fun BigDecimal.won(): String = "${number()}원"
