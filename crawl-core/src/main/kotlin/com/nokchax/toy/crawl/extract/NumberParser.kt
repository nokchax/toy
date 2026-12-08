package com.nokchax.toy.crawl.extract

import java.math.BigDecimal
import java.math.RoundingMode

object NumberParser {
    private val NUMBER = Regex("""\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:\.\d+)?""")

    private const val MAX_INTEGER_DIGITS = 16

    fun parseFirstNumber(text: String): BigDecimal? {
        val match = NUMBER.find(text) ?: return null
        val number = BigDecimal(match.value.replace(",", "")).setScale(2, RoundingMode.HALF_UP)
        return number.takeIf { it.precision() - it.scale() <= MAX_INTEGER_DIGITS }
    }
}
