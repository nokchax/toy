package com.nokchax.toy.crawl.extract

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 항목 글자에서 값 추이에 쓸 숫자를 읽는다. 처음 나오는 숫자 하나를 쓴다.
 * "2,249,000원" → 2249000, "$1,299.99" → 1299.99, "품절" → null
 * "10% 할인 2,249,000원" 처럼 앞에 다른 숫자가 있으면 그 숫자를 읽으므로, selector 를 숫자 부분만 고르게 한다.
 */
object NumberParser {
    private val NUMBER = Regex("""\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:\.\d+)?""")

    /** crawl_values.num_value 는 decimal(18, 2): 정수부 16자리까지 */
    private const val MAX_INTEGER_DIGITS = 16

    fun parse(text: String): BigDecimal? {
        val match = NUMBER.find(text) ?: return null
        val number = BigDecimal(match.value.replace(",", "")).setScale(2, RoundingMode.HALF_UP)
        return number.takeIf { it.precision() - it.scale() <= MAX_INTEGER_DIGITS }
    }
}
