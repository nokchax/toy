package com.nokchax.toy.crawl.order

import com.nokchax.toy.crawl.config.CrawlProperties
import com.nokchax.toy.crawl.fetch.FetchException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration

/** 실제 브라우저 없이: 주소가 없으면 분명한 오류, 열린 로그인 창이 없으면 닫을 것도 없다 */
class OrderBrowserTest {
    private val browser = OrderBrowser(CrawlProperties(), Clock.systemUTC())

    @Test
    fun `주소가 없으면 꺼져 있고 열려고 하면 설정 오류`() {
        assertThat(browser.enabled).isFalse()
        assertThatThrownBy { browser.openLogin("https://nid.naver.com", Duration.ofMinutes(1)) }
            .isInstanceOf(FetchException::class.java)
            .hasMessageContaining("toy.crawl.order-browser.url")
        assertThatThrownBy { browser.inspect("https://pay.naver.com") }.isInstanceOf(FetchException::class.java)
        assertThat(browser.closeLogin()).isFalse()
    }
}
