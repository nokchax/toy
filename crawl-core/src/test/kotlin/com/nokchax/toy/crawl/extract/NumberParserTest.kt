package com.nokchax.toy.crawl.extract

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.math.BigDecimal

class NumberParserTest {

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "2,249,000원          | 2249000.00",
            "판매가 2,249,000 원   | 2249000.00",
            "$1,299.99            | 1299.99",
            "12000                | 12000.00",
            "0.125                | 0.13",
            "10% 할인 2,249,000원  | 10.00",
        ],
    )
    fun `처음 나오는 숫자를 읽는다`(text: String, expected: String) {
        assertThat(NumberParser.parseFirstNumber(text)).isEqualByComparingTo(BigDecimal(expected))
    }

    @ParameterizedTest
    @CsvSource("품절", "가격 문의", "''", "12345678901234567")
    fun `숫자가 없거나 너무 크면 null`(text: String) {
        assertThat(NumberParser.parseFirstNumber(text)).isNull()
    }
}
