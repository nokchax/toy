package com.nokchax.toy.web.web

import com.nokchax.toy.common.domain.crawl.FetchMethod
import com.nokchax.toy.common.domain.crawl.NotifyMode
import com.nokchax.toy.common.domain.crawl.SelectorType
import com.nokchax.toy.crawl.service.CrawlView
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.ZonedDateTime

class CrawlRowTest {
    private val crawl = CrawlView(
        id = 1,
        name = " gpu",
        url = "https://www.example.com/gpu",
        selector = "div",
        selectorType = SelectorType.CSS,
        cron = "10m",
        notifyMode = NotifyMode.NEW_ITEMS,
        fetchMethod = FetchMethod.HTTP,
        active = true,
        trackValue = false,
        nextRunAt = ZonedDateTime.parse("2026-12-22T15:00:00+09:00[Asia/Seoul]"),
        lastRunAt = null,
        failCount = 0,
        filters = emptyList(),
    )

    @Test
    fun `첫 글자는 대문자로, 주소는 www 를 뺀 호스트로 줄인다`() {
        assertThat(CrawlRow.of(crawl)).extracting("initial", "desc").containsExactly("G", "example.com · 10m · 처음 보는 항목이 생기면")
        assertThat(CrawlRow.of(crawl.copy(name = " ", url = "주소 아님"))).extracting("initial", "desc").containsExactly("?", "주소 아님 · 10m · 처음 보는 항목이 생기면")
    }

    @Test
    fun `상태는 연속 실패, 꺼짐, 다음 실행 순서로 보인다`() {
        assertThat(CrawlRow.of(crawl.copy(failCount = 2, active = false))).extracting("status", "failing").containsExactly("연속 실패 2", true)
        assertThat(CrawlRow.of(crawl.copy(active = false))).extracting("status", "failing").containsExactly("꺼짐", false)
        assertThat(CrawlRow.of(crawl).status).isEqualTo("다음 12-22 15:00")
        assertThat(CrawlRow.of(crawl.copy(nextRunAt = null)).status).isEmpty()
    }

    @Test
    fun `모르는 기간은 30일로 본다`() {
        assertThat(ValueRange.from("7d")).isEqualTo(ValueRange.WEEK)
        assertThat(ValueRange.from("이상함")).isEqualTo(ValueRange.MONTH)
        assertThat(ValueRange.from(null)).isEqualTo(ValueRange.MONTH)
    }
}
