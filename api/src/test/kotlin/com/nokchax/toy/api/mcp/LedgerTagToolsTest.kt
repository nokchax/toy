package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionTagRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate

@SpringBootTest
@ActiveProfiles("test")
class LedgerTagToolsTest(
    @Autowired private val tools: LedgerTagTools,
    @Autowired private val paymentTools: LedgerPaymentTools,
    @Autowired private val manualPaymentTools: LedgerManualPaymentTools,
    @Autowired private val deletionTools: LedgerPaymentDeletionTools,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val transactionTagRepository: LedgerTransactionTagRepository,
    @Autowired private val clock: Clock,
    @Autowired private val ledger: LedgerToolsFixture,
) {
    @BeforeEach
    @AfterEach
    fun reset() = ledger.reset()

    @Test
    fun `기간 태그는 그 기간 결제와 새로 기록한 결제에 붙고, 뗀 결제는 합계에서 빠지며, 태그를 지워도 결제는 남는다`() {
        val saved = ledger.payment()
        val today = LocalDate.now(clock)

        val tag = tools.createTag("#공주여행", today.minusDays(1).toString(), today.plusDays(1).toString())
        assertThat(tag.name).isEqualTo("공주여행")
        assertThat(tag.added).isEqualTo(1)

        val manual = manualPaymentTools.addManual("공산성 매점", BigDecimal("3000"), listOf(ItemInput("생수", null, BigDecimal("3000"), "식비 > 외식", null)))
        assertThat(manual.tags).containsExactly("공주여행")

        val report = tools.tagReport("공주여행")
        assertThat(report.total.amount).isEqualByComparingTo("21100")
        assertThat(report.payments.map { it.merchant }).containsExactly("맥스 스토어", "공산성 매점")
        assertThat(report.categories.map { it.major }).containsExactly("미분류", "식비")
        assertThat(paymentTools.transactions(7).map { it.tags }).containsOnly(listOf("공주여행"))

        tools.untagTransaction(saved.id, "공주여행")
        assertThat(tools.tagReport("공주여행").total.amount).isEqualByComparingTo("3000")
        assertThatThrownBy { tools.untagTransaction(saved.id, "공주여행") }.hasMessageContaining("태그가 없다")
        assertThat(tools.tagTransaction(saved.id, "출장").added).isEqualTo(1)
        assertThat(tools.tags().map { it.name to it.total.amount.toInt() }).containsExactly("출장" to 18100, "공주여행" to 3000)
        assertThatThrownBy { tools.createTag("공주 여행", null, null) }.hasMessageContaining("띄어쓰기")

        assertThat(tools.deleteTag("공주여행")).isEqualTo(1)
        deletionTools.deleteTransaction(saved.id)
        assertThat(tools.tags().single().total.count).isZero()
        assertThat(transactionTagRepository.findAll()).isEmpty()
        assertThat(transactionRepository.findAll().map { it.amount.toInt() }).containsExactly(3000)
    }
}
