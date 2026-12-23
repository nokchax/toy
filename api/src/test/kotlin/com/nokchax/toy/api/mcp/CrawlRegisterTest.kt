package com.nokchax.toy.api.mcp

import com.nokchax.toy.api.api.CrawlApiController
import com.nokchax.toy.api.api.RegisterRequest
import com.nokchax.toy.api.api.RegisterResponse
import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.crawl.FetchMethod
import com.nokchax.toy.common.domain.crawl.NotifyMode
import com.nokchax.toy.common.domain.crawl.SelectorType
import com.nokchax.toy.crawl.service.CrawlRegistrationService
import com.nokchax.toy.crawl.service.CrawlService
import com.nokchax.toy.crawl.service.CrawlValueService
import com.nokchax.toy.crawl.service.CrawlView
import com.nokchax.toy.crawl.service.Preview
import com.nokchax.toy.crawl.service.RegisterCrawl
import com.nokchax.toy.crawl.service.RegisteredCrawl
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class CrawlRegisterTest {
    private val crawlService = mock(CrawlService::class.java)
    private val registrationService = mock(CrawlRegistrationService::class.java)
    private val valueService = mock(CrawlValueService::class.java)
    private val clock = Clock.fixed(Instant.parse("2026-12-22T03:00:00Z"), ZoneId.of("Asia/Seoul"))
    private val properties = ToyProperties(ownerChatId = 100)
    private val tools = CrawlTools(crawlService, registrationService, valueService, clock, properties)
    private val controller = CrawlApiController(crawlService, registrationService, valueService, clock, properties)

    private val basic = RegisterCrawl(100, "환율", "https://example.com", ".rate", SelectorType.CSS, "10m", NotifyMode.NEW_ITEMS, FetchMethod.HTTP)
    private val detailed = RegisterCrawl(100, "환율", "https://example.com", "//b", SelectorType.XPATH, "1h", NotifyMode.CHANGED, FetchMethod.BROWSER)

    @Test
    fun `비운 값은 기본값으로 등록하고, 등록한 크롤과 미리보기를 돌려준다`() {
        val expected = registered(basic)

        assertThat(tools.registerCrawl("환율", "https://example.com", ".rate", null, null, null, null)).isEqualTo(expected)
        assertThat(controller.register(RegisterRequest("환율", "https://example.com", ".rate"))).isEqualTo(expected)
    }

    @Test
    fun `넘긴 값은 그대로 등록한다`() {
        val expected = registered(detailed)

        assertThat(tools.registerCrawl("환율", "https://example.com", "//b", SelectorType.XPATH, "1h", NotifyMode.CHANGED, FetchMethod.BROWSER)).isEqualTo(expected)
        assertThat(controller.register(RegisterRequest("환율", "https://example.com", "//b", SelectorType.XPATH, "1h", NotifyMode.CHANGED, FetchMethod.BROWSER))).isEqualTo(expected)
    }

    @Test
    fun `값 추이는 며칠 전부터인지를 시각으로 바꾸고, 없으면 전체를 본다`() {
        val weekAgo = ZonedDateTime.now(clock).minusDays(7)
        tools.crawlValues(1, 7)
        controller.values(1, 7)
        tools.crawlValues(2, null)
        controller.values(2, null)

        verify(valueService, times(2)).values(100, 1, weekAgo)
        verify(valueService, times(2)).values(100, 2, null)
    }

    private fun registered(command: RegisterCrawl): RegisterResponse {
        val crawl = CrawlView(1, command.name, command.url, command.selector, command.selectorType, command.cron, command.notifyMode, command.fetchMethod, true, false, null, null, 0, emptyList())
        val preview = Preview(command.url, 0, emptyList())
        `when`(registrationService.register(command)).thenReturn(RegisteredCrawl(crawl, preview))
        return RegisterResponse(crawl, preview)
    }
}
