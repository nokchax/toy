package com.nokchax.toy.external.web

import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.ledger.TransactionView
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.ZonedDateTime

class TagRowTest {
    private fun view(krw: String?, tags: List<String>, canceled: Boolean = false) = TransactionView(
        id = 1,
        paidAt = ZonedDateTime.parse("2026-11-29T22:54:00+09:00[Asia/Seoul]"),
        amount = BigDecimal(krw ?: "10"),
        currency = if (krw == null) "USD" else "KRW",
        amountKrw = krw?.let { BigDecimal(it) },
        fxRate = null,
        merchant = "가게",
        paymentMethod = null,
        installmentMonths = 0,
        canceledAt = if (canceled) ZonedDateTime.parse("2026-11-30T10:00:00+09:00[Asia/Seoul]") else null,
        rawMessageId = null,
        questionStatus = null,
        answer = null,
        source = LedgerTransactionSource.MANUAL,
        category = null,
        items = emptyList(),
        tags = tags,
    )

    @Test
    fun `태그마다 취소 · 환산 전을 뺀 합계를 많이 쓴 순서로, 비율은 이 달 합계 대비`() {
        val rows = TagRow.of(
            listOf(
                view("30000", listOf("공주여행", "가족")),
                view("20000", listOf("공주여행")),
                view("10000", listOf("가족")),
                view("99000", listOf("공주여행"), canceled = true),
                view(null, listOf("가족")),
                view("40000", emptyList()),
            ),
            BigDecimal("100000"),
        )

        assertThat(rows.map { it.name }).containsExactly("공주여행", "가족")
        assertThat(rows[0].amount).isEqualTo("50,000원")
        assertThat(rows[0].count).isEqualTo(2)
        assertThat(rows[0].percent).isEqualTo(50)
        assertThat(rows[0].anchor).isEqualTo("t-공주여행")
        assertThat(rows[1].amount).isEqualTo("40,000원")
        assertThat(rows[1].count).isEqualTo(2)
    }

    @Test
    fun `태그가 붙은 결제가 없으면 빈 목록 (섹션을 숨긴다)`() {
        assertThat(TagRow.of(listOf(view("1000", emptyList())), BigDecimal("1000"))).isEmpty()
    }
}
