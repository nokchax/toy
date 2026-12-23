package com.nokchax.toy.common.ledger

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class LedgerTextTest {
    @Test
    fun `원화는 원, 외화는 통화 코드를 붙인다`() {
        assertThat(BigDecimal("9000.00").money("KRW")).isEqualTo("9,000원")
        assertThat(BigDecimal("1234.50").money("USD")).isEqualTo("1,234.5 USD")
    }

    @Test
    fun `수량은 둘부터 적는다`() {
        assertThat(itemLabel("볼펜", 1)).isEqualTo("볼펜")
        assertThat(itemLabel("볼펜", 2)).isEqualTo("볼펜 ×2")
    }
}
