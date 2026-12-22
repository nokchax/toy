package com.nokchax.toy.crawl.order

import org.openqa.selenium.JavascriptExecutor
import org.openqa.selenium.WebDriver
import java.time.Duration
import java.time.Instant

class BrowserSession(
    private val driver: WebDriver,
    private val settle: Duration,
) {
    val url: String get() = runCatching { driver.currentUrl }.getOrNull().orEmpty()

    fun open(url: String) {
        driver.get(url)
        Thread.sleep(settle)
    }

    /** 비동기 스크립트: 마지막 인자(콜백)에 결과를 넘긴다 */
    fun script(asyncScript: String, vararg args: Any): Any? = (driver as JavascriptExecutor).executeAsyncScript(asyncScript, *args)
}

data class ApiResponse(
    val status: Int,
    val contentType: String,
    val body: String,
    val bodyLength: Int,
)

data class LoginStatus(
    val url: String,
    val closeAt: Instant,
)

data class PageSnapshot(
    val url: String,
    val title: String,
    val text: String,
    val textLength: Int,
    val cookieNames: List<String>,
    val dataRequests: List<String> = emptyList(),
)
