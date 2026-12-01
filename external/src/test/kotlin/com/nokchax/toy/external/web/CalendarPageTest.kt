package com.nokchax.toy.external.web

import com.nokchax.toy.common.calendar.CalendarEventView
import com.nokchax.toy.common.calendar.CalendarService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders

/** 캘린더 화면: 받은 일정이 달력 칸과 날짜별 목록에 보인다 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CalendarPageTest(
    @Autowired private val mockMvc: MockMvc,
) {
    @MockitoBean
    private lateinit var calendarService: CalendarService

    private fun owner(path: String) = mockMvc.perform(MockMvcRequestBuilders.get(path).with(oauth2Login().attributes { it["id"] = "owner-naver-id" })).andReturn().response

    @Test
    fun `받은 일정이 달력 칸과 날짜별 목록에 보인다`() {
        `when`(calendarService.list("2026-11-29", "2027-01-02", null)).thenReturn(
            listOf(
                CalendarEventView("a", "월세 입금 필요", "2026-12-03 11:30", "2026-12-03 12:30", false, null, null),
                CalendarEventView("b", "공주 여행", "2026-12-04", "2026-12-05", true, "공주", null),
            ),
        )

        val body = owner("/calendar?month=2026-12").getContentAsString(Charsets.UTF_8)

        assertThat(body).contains("2개", "월세 입금 필요", "11:30–12:30", "공주 여행", "12/4–12/5 · 공주", "<section class=\"agenda-day\" id=\"d-2026-12-04\">", "href=\"#d-2026-12-04\"")
    }
}
