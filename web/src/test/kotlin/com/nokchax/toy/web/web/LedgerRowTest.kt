package com.nokchax.toy.web.web

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.ledger.item.ItemView
import com.nokchax.toy.common.ledger.query.TransactionView
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.ZonedDateTime

class LedgerRowTest {
    private val stationery = Category("생활", "문구")

    private fun item(name: String, quantity: Int = 1) = ItemView(name, quantity, null, stationery, null)

    private fun view(items: List<ItemView>, category: Category? = stationery) = TransactionView(
        id = 1,
        paidAt = ZonedDateTime.parse("2026-11-29T22:54:00+09:00[Asia/Seoul]"),
        amount = BigDecimal("18100"),
        currency = "KRW",
        amountKrw = BigDecimal("18100"),
        fxRate = null,
        merchant = "맥스 스토어",
        paymentMethod = "신한카드(1234)",
        installmentMonths = 0,
        canceledAt = null,
        rawMessageId = null,
        questionStatus = null,
        answer = null,
        source = LedgerTransactionSource.NOTIFICATION,
        category = category,
        items = items,
        tags = emptyList(),
    )

    @Test
    fun `같은 품목은 수량을 합치고, 두 가지 넘으면 외 N개로 줄인다`() {
        val row = LedgerRow.of(view(listOf(item("볼펜 0.7"), item("볼펜 0.7"), item("고시펜", 2), item("지우개"), item("자"))))

        assertThat(row.what).isEqualTo("볼펜 0.7 ×2, 고시펜 ×2 외 2개")
        assertThat(row.title).isEqualTo("볼펜 0.7 ×2, 고시펜 ×2 외 2개")
        assertThat(row.sub).isEqualTo("맥스 스토어")
        assertThat(row.time).isEqualTo("22:54")
        assertThat(row.category).isEqualTo("문구")
    }

    @Test
    fun `답을 기다리는 결제는 가게가 큰 줄, 품목 없이 답만 있으면 답이 큰 줄`() {
        val waiting = LedgerRow.of(view(emptyList(), category = null).copy(questionStatus = LedgerQuestionStatus.ASKED))
        assertThat(waiting.title).isEqualTo("맥스 스토어")
        assertThat(waiting.sub).isEqualTo("답 기다리는 중")

        val answered = LedgerRow.of(view(emptyList()).copy(questionStatus = LedgerQuestionStatus.ANSWERED, answer = "볼펜 몇 자루"))
        assertThat(answered.title).isEqualTo("볼펜 몇 자루")
        assertThat(answered.sub).isEqualTo("맥스 스토어")
    }

    @Test
    fun `환급은 받은 돈으로 + 를 붙여 보이고, 원거래 없는 취소는 음수 그대로 보인다`() {
        val minus = view(emptyList()).copy(amount = BigDecimal("-39840"), amountKrw = BigDecimal("-39840"))
        val refund = LedgerRow.of(minus.copy(refund = true))

        assertThat(refund.amount).isEqualTo("+39,840원")
        assertThat(refund.refund).isTrue()
        assertThat(refund.krwValue).isEqualTo(-39840L)
        assertThat(LedgerRow.of(minus)).extracting("amount", "refund").containsExactly("-39,840원", false)
    }

    @Test
    fun `품목도 분류도 없으면 결제수단을 보이고 꼬리표는 없다`() {
        val row = LedgerRow.of(view(emptyList(), category = null))

        assertThat(row.what).isEqualTo("신한카드(1234)")
        assertThat(row.title).isEqualTo("맥스 스토어")
        assertThat(row.sub).isEqualTo("신한카드(1234)")
        assertThat(row.category).isNull()
    }
}
