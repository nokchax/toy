package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import java.math.BigDecimal

@SpringBootTest
@ActiveProfiles("test")
class LedgerManualPaymentToolsTest(
    @Autowired private val tools: LedgerManualPaymentTools,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val ledger: LedgerToolsFixture,
) {
    private val kimchiStew = ItemInput("김치찌개", null, BigDecimal("9000"), "식비 > 외식", null)

    @BeforeEach
    @AfterEach
    fun reset() = ledger.reset()

    @Test
    fun `직접 지출을 품목과 함께 기록하고, 금액이 없거나 없는 분류면 거절한다`() {
        val manual = tools.addManual("김밥천국", BigDecimal("9000"), listOf(kimchiStew))

        assertThat(manual.payment.merchant).isEqualTo("김밥천국")
        assertThat(manual.items.single().category).isEqualTo(Category("식비", "외식"))
        assertThatThrownBy { tools.addManual("x", BigDecimal.ZERO, emptyList()) }.hasMessageContaining("금액")
        assertThatThrownBy { tools.addManual("x", BigDecimal.ONE, listOf(ItemInput("y", null, null, "없는 분류", null))) }.hasMessageContaining("없는 분류")
    }

    @Test
    fun `가게 이름 없이 직접 기록하면 수동 입력으로 남는다`() {
        val manual = tools.addManual(" ", BigDecimal("9000"), listOf(kimchiStew))

        assertThat(manual.payment.merchant).isEqualTo("수동 입력")
        assertThat(manual.payment.paymentMethod).isNull()
        assertThat(transactionRepository.findById(manual.transactionId).orElseThrow().source).isEqualTo(LedgerTransactionSource.MANUAL)
    }
}
