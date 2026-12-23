package com.nokchax.toy.common.function

import java.math.BigDecimal
import java.text.DecimalFormat

/** 1,234.5 (소수는 둘째 자리까지) */
fun BigDecimal.number(): String = DecimalFormat("#,##0.##").format(this)

/** 1,234.5원 */
fun BigDecimal.won(): String = "${number()}원"
