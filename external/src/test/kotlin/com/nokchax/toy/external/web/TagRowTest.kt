package com.nokchax.toy.external.web

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.ledger.query.TransactionView
import com.nokchax.toy.common.ledger.summary.CategoryAmount
import com.nokchax.toy.common.ledger.summary.MonthBreakdown
import com.nokchax.toy.common.ledger.summary.Total
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.YearMonth
import java.time.ZonedDateTime

class TagRowTest {
    private fun view(krw: String?, tags: List<String>, canceled: Boolean = false, category: Category? = null) = TransactionView(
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
        category = category,
        items = emptyList(),
        tags = tags,
    )

    private val food = Category("식비", "외식")
    private val cafe = Category("간식", "카페")

    /** 공주여행 식비 30,000 (가족 태그도) · 공주여행 카페 20,000 · 평소 식비 40,000 · 평소 카페 10,000, 취소 · 환산 전은 빠진다. 이 달 합계 100,000 */
    private val month = listOf(
        view("30000", listOf("공주여행", "가족"), category = food),
        view("20000", listOf("공주여행"), category = cafe),
        view("40000", emptyList(), category = food),
        view("10000", emptyList(), category = cafe),
        view("99000", listOf("공주여행"), canceled = true, category = food),
        view(null, listOf("가족"), category = food),
    )

    @Test
    fun `태그마다 취소 · 환산 전을 뺀 합계를 많이 쓴 순서로, 비율은 이 달 합계 대비`() {
        val rows = TagRow.of(month, BigDecimal("100000"))

        assertThat(rows.map { it.name }).containsExactly("공주여행", "가족")
        assertThat(rows[0].amount).isEqualTo("50,000원")
        assertThat(rows[0].count).isEqualTo(2)
        assertThat(rows[0].percent).isEqualTo(50)
        assertThat(rows[0].anchor).isEqualTo("t-공주여행")
        assertThat(rows[1].amount).isEqualTo("30,000원")
        assertThat(rows[1].count).isEqualTo(1)
    }

    @Test
    fun `태그가 붙은 결제가 없으면 빈 목록 (태그 줄 · 구분선을 숨긴다)`() {
        assertThat(TagRow.of(listOf(view("1000", emptyList())), BigDecimal("1000"))).isEmpty()
        assertThat(TagRow.stackStyle(listOf(view("1000", emptyList())), BigDecimal("1000"))).isNull()
    }

    @Test
    fun `태그가 붙은 결제는 분류 줄에서 빠지고, 태그가 여럿이어도 한 번만 빠진다`() {
        val shares = ShareRow.untagged(month, BigDecimal("100000"))

        assertThat(shares.map { it.major }).containsExactly("식비", "간식")
        assertThat(shares.map { it.amount }).containsExactly("40,000원", "10,000원")
        assertThat(shares.map { it.percent }).containsExactly(40, 10)
        // 비중 막대의 태그 몫: 30,000 + 20,000 (태그 둘 붙은 결제도 한 번)
        assertThat(TagRow.stackStyle(month, BigDecimal("100000"))).isEqualTo("width: 50.0%")
    }

    @Test
    fun `태그가 다 붙은 분류는 분류 줄에서 사라진다`() {
        val shares = ShareRow.untagged(listOf(view("20000", listOf("공주여행"), category = cafe), view("40000", emptyList(), category = food)), BigDecimal("60000"))

        assertThat(shares.map { it.major }).containsExactly("식비")
    }

    @Test
    fun `통계 재료의 tagged 는 분류별 태그 몫이고 고른 달에만 붙는다`() {
        val tagged = StatsData.tagged(month)
        assertThat(tagged).containsExactlyInAnyOrderEntriesOf(mapOf("식비>외식" to 30000L, "간식>카페" to 20000L))

        val groups = listOf(CategoryAmount("식비", "외식", BigDecimal("70000"), 2), CategoryAmount("간식", "카페", BigDecimal("30000"), 2))
        val data = StatsData.of(
            listOf(
                MonthBreakdown(YearMonth.of(2026, 10), Total(BigDecimal("100000"), 4, 0), groups),
                MonthBreakdown(YearMonth.of(2026, 11), Total(BigDecimal("100000"), 4, 0), groups),
            ),
            30,
            tagged,
        )

        assertThat(data.months[0].groups.map { it.tagged }).containsExactly(0L, 0L)
        assertThat(data.months[1].groups.map { it.tagged }).containsExactly(30000L, 20000L)
        assertThat(data.months[1].groups.map { it.amount }).containsExactly(70000L, 30000L)
    }
}
