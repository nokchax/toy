package com.nokchax.toy.web.web

import com.nokchax.toy.common.ledger.summary.CategoryAmount
import com.nokchax.toy.common.ledger.summary.CategoryShare
import com.nokchax.toy.common.ledger.summary.MinorShare
import com.nokchax.toy.common.ledger.summary.MonthBreakdown
import com.nokchax.toy.common.ledger.summary.MonthReport
import com.nokchax.toy.common.ledger.summary.Total
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.YearMonth

class LedgerStatsTest {
    private val november = YearMonth.of(2026, 11)

    private fun report(total: String, previous: String) = MonthReport(
        month = november,
        total = Total(BigDecimal(total), 3, 1),
        previous = Total(BigDecimal(previous), 2, 0),
        dailyAverage = BigDecimal("1000"),
        categories = emptyList(),
        topMerchants = emptyList(),
    )

    @Test
    fun `지난달과 비교한 말은 더 · 덜 · 똑같이, 지난달이 0 이면 없다`() {
        assertThat(MonthStats.of(report("30000", "20000"))).isEqualTo(MonthStats("30,000원", 3, "1,000원", "20,000원", "10,000원 더 썼어요 (▲50%)", true, 1))
        assertThat(MonthStats.of(report("10000", "30000"))).extracting("change", "up").containsExactly("20,000원 덜 썼어요 (▼67%)", false)
        assertThat(MonthStats.of(report("10000", "10000"))).extracting("change", "up").containsExactly("똑같이 썼어요", false)
        assertThat(MonthStats.of(report("10000", "0"))).extracting("change", "up").containsExactly(null, true)
    }

    @Test
    fun `분류는 네 개까지 보이고 나머지는 그 외로 합친다`() {
        val shares = listOf(0.4, 0.3, 0.1, 0.1, 0.06, 0.04).mapIndexed { i, ratio ->
            CategoryShare("분류$i", BigDecimal(1000 - i * 100), ratio, listOf(MinorShare("가$i", BigDecimal.ONE), MinorShare("나$i", BigDecimal.ONE)))
        }

        val rows = ShareRow.top(shares)

        assertThat(rows.first()).isEqualTo(ShareRow("분류0", "가0 · 나0", "1,000원", 40, "width: 40.0%", "c1"))
        assertThat(rows.last()).isEqualTo(ShareRow("그 외", "분류4 · 분류5", "1,100원", 10, "width: 10.0%", "c5"))
        assertThat(rows).hasSize(5)
        assertThat(ShareRow.top(shares.take(4))).hasSize(4)
    }

    @Test
    fun `달마다 막대는 최근 달이 위, 가장 많이 쓴 달이 가득 차고 음수는 0 이다`() {
        val totals = listOf("-500", "20000", "5000").mapIndexed { i, amount -> month(november.minusMonths(2L - i), amount) }

        assertThat(MonthRow.of(totals, november)).containsExactly(
            MonthRow("11월", "2026-11", "5,000원", "width: 25.0%", true),
            MonthRow("10월", "2026-10", "20,000원", "width: 100.0%", false),
            MonthRow("9월", "2026-09", "-500원", "width: 0.0%", false),
        )
        assertThat(MonthRow.of(listOf(month(november, "0")), november).single().widthStyle).isEqualTo("width: 0.0%")
    }

    @Test
    fun `통계 JSON 의 이름과 태그 몫 (태그 몫은 마지막 달에만, 금액을 넘지 않게)`() {
        val food = CategoryAmount("식비", "외식", BigDecimal("1000.5"), 2)
        val refund = CategoryAmount("환불", null, BigDecimal("-300"), 1)
        val breakdown = listOf(month(november.minusMonths(1), "700", food, refund), month(november, "700", food, refund))

        val json = JsonMapper.builder().build().writeValueAsString(StatsData.of(breakdown, 30, mapOf("식비>외식" to 5000L)))

        fun groups(foodTagged: Int, refundTagged: Int) = """[{"key":"식비>외식","major":"식비","minor":"외식","amount":1001,"count":2,"tagged":$foodTagged},""" +
            """{"key":"환불>","major":"환불","minor":null,"amount":-300,"count":1,"tagged":$refundTagged}]"""
        val mapper = JsonMapper.builder().build()
        assertThat(mapper.readTree(json)).isEqualTo(
            mapper.readTree(
                """{"days":30,"months":[{"label":"10월","count":3,"unconverted":0,"groups":${groups(0, 0)}},""" +
                    """{"label":"11월","count":3,"unconverted":0,"groups":${groups(1001, -300)}}]}""",
            ),
        )
    }

    private fun month(month: YearMonth, total: String, vararg categories: CategoryAmount) = MonthBreakdown(month, Total(BigDecimal(total), 3, 0), categories.toList())
}
