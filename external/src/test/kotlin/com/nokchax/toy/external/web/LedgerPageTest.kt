package com.nokchax.toy.external.web

import com.nokchax.toy.common.calendar.CalendarService
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.ledger.LedgerQueryService
import com.nokchax.toy.common.ledger.TransactionView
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

/** 가계부 화면: 태그가 붙은 결제가 있으면 태그별 합계가 보이고, 없으면 섹션을 숨긴다 */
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

    private fun view(id: Long, krw: String, tags: List<String>) = TransactionView(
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
        category = null,
        items = emptyList(),
        tags = tags,
    )

    @Test
    fun `태그가 붙은 결제가 있으면 태그별 합계를 보이고, 결제 줄에 태그를 data-tags 로 단다`() {
        `when`(queryService.transactions(anyLong(), any(ZonedDateTime::class.java) ?: ZonedDateTime.now())).thenReturn(listOf(view(1, "30000", listOf("공주여행", "가족")), view(2, "12000", listOf("공주여행"))))

        val body = owner("/ledger?month=2026-11").getContentAsString(Charsets.UTF_8)

        assertThat(body).contains("<h2>태그별</h2>", "id=\"tag-legend\"", "🔖 공주여행", "42,000원", "2건", "data-tag=\"가족\"", "data-tags=\"공주여행 가족\"")
    }

    @Test
    fun `태그가 붙은 결제가 없으면 태그별 섹션을 숨긴다`() {
        `when`(queryService.transactions(anyLong(), any(ZonedDateTime::class.java) ?: ZonedDateTime.now())).thenReturn(listOf(view(1, "30000", emptyList())))

        val body = owner("/ledger?month=2026-11").getContentAsString(Charsets.UTF_8)

        assertThat(body).contains("가게1").doesNotContain("<h2>태그별</h2>", "id=\"tag-legend\"", "data-tags=")
    }
}
