package com.nokchax.toy.crawl.config

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("toy.crawl")
data class CrawlProperties(
    val userAgent: String = "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_0) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36",
    val timeout: Duration = Duration.ofSeconds(10),
    val maxBodyBytes: Int = 5 * 1024 * 1024,
    val maxItems: Int = 200,
    val maxFailures: Int = 5,
    val maxCrawlsPerChat: Int = 30,
    val previewSize: Int = 5,
    val maxItemsPerMessage: Int = 10,
    val concurrency: Int = 4,
    val browser: Browser = Browser(),
    val orderBrowser: OrderBrowser = OrderBrowser(),
) {
    data class OrderBrowser(
        val url: String? = null,
        val profileDir: String = "/home/seluser/order-profile",
        val pageLoadTimeout: Duration = Duration.ofSeconds(30),
        val settle: Duration = Duration.ofSeconds(3),
        val readTimeout: Duration = Duration.ofMinutes(2),
    )

    data class Browser(
        val url: String? = null,
        val pageLoadTimeout: Duration = Duration.ofSeconds(30),
        val waitTimeout: Duration = Duration.ofSeconds(10),
        /** 브라우저 응답을 기다리는 최대 시간. 세션이 꽉 차서 줄을 서는 시간도 포함한다 */
        val readTimeout: Duration = Duration.ofMinutes(2),
    )
}
