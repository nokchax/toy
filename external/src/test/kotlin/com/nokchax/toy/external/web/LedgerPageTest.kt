package com.nokchax.toy.external.web

import com.nokchax.toy.common.calendar.CalendarService
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.ledger.query.LedgerQueryService
import com.nokchax.toy.common.ledger.query.TransactionView
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import java.math.BigDecimal
import java.time.ZonedDateTime

/** 가계부 화면: 태그가 붙은 결제가 있으면 분류 요약 맨 위에 태그 줄을 보이고 분류 줄에서는 빼며, 없으면 태그 줄 · 구분선을 숨긴다 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LedgerPageTest(
    @Autowired private val mockMvc: MockMvc,
) {
    @MockitoBean
    private lateinit var queryService: LedgerQueryService

    @MockitoBean
    private lateinit var calendarService: CalendarService

    private fun owner(path: String) = mockMvc.perform(MockMvcRequestBuilders.get(path).with(oauth2Login().attributes { it["id"] = "owner-naver-id" })).andReturn().response

    private fun view(id: Long, krw: String, tags: List<String>, category: Category? = null) = TransactionView(
        id = id,
        paidAt = ZonedDateTime.parse("2026-11-2${id}T12:00:00+09:00[Asia/Seoul]"),
        amount = BigDecimal(krw),
        currency = "KRW",
        amountKrw = BigDecimal(krw),
        fxRate = null,
        merchant = "가게$id",
        paymentMethod = null,
        installmentMonths = 0,
        canceledAt = null,
        rawMessageId = null,
        questionStatus = null,
        answer = null,
        source = LedgerTransactionSource.MANUAL,
        category = category,
        items = emptyList(),
        tags = tags,
    )

    private fun page(vararg views: TransactionView): String {
        `when`(queryService.transactions(anyLong(), any(ZonedDateTime::class.java) ?: ZonedDateTime.now())).thenReturn(views.toList())
        return owner("/ledger?month=2026-11").getContentAsString(Charsets.UTF_8)
    }

    /** 분류 줄 (태그 미포함) 부분만 */
    private fun categoryLegend(body: String) = body.substringAfter("id=\"stat-legend\"").substringBefore("id=\"stat-off-list\"")

    @Test
    fun `태그가 붙은 결제가 있으면 분류 요약 맨 위에 태그 줄과 구분선을 보이고, 결제 줄에 태그를 data-tags 로 단다`() {
        val body = page(view(1, "30000", listOf("공주여행", "가족")), view(2, "12000", listOf("공주여행")), view(3, "5000", emptyList()))

        assertThat(body).contains("id=\"tag-legend\"", "🔖 공주여행", "42,000원", "2건", "data-tag=\"가족\"", "data-tags=\"공주여행 가족\"", "태그 미포함")
        assertThat(body).doesNotContain("<h2>태그별</h2>")
        assertThat(listOf(body.indexOf("id=\"tag-legend\""), body.indexOf("태그 미포함"), body.indexOf("id=\"stat-legend\""))).isSorted().doesNotContain(-1)
    }

    @Test
    fun `태그가 붙은 결제는 분류 줄 합계에서 빠진다`() {
        val food = Category("식비", "외식")
        val body = page(view(1, "30000", listOf("공주여행"), food), view(2, "12000", emptyList(), food), view(3, "8000", listOf("공주여행"), Category("숙박")))

        val legend = categoryLegend(body)
        assertThat(legend).contains("식비", "12,000원").doesNotContain("42,000원", "숙박")
    }

    @Test
    fun `태그가 붙은 결제가 없으면 태그 줄과 구분선을 숨긴다`() {
        val body = page(view(1, "30000", emptyList()))

        assertThat(body).contains("가게1", "30,000원").doesNotContain("id=\"tag-legend\"", "태그 미포함", "data-tags=", "tag-seg")
        assertThat(categoryLegend(body)).contains("미분류", "30,000원")
    }
}
