package com.nokchax.toy.crawl.order

import com.nokchax.toy.crawl.config.CrawlProperties
import com.nokchax.toy.crawl.fetch.FetchException
import com.nokchax.toy.crawl.fetch.firstLine
import com.nokchax.toy.crawl.fetch.remoteDriver
import io.github.oshai.kotlinlogging.KotlinLogging
import org.openqa.selenium.By
import org.openqa.selenium.JavascriptExecutor
import org.openqa.selenium.WebDriver
import org.openqa.selenium.WebDriverException
import org.openqa.selenium.chrome.ChromeOptions
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Component
class OrderBrowser(
    properties: CrawlProperties,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}
    private val settings = properties.orderBrowser

    // 같은 프로필은 한 번에 하나의 브라우저만 쓸 수 있으므로 세션은 하나씩만 연다.
    private val lock = ReentrantLock()

    @Volatile
    private var login: LoginWindow? = null

    val enabled: Boolean get() = !settings.url.isNullOrBlank()

    fun openLogin(url: String, duration: Duration): LoginStatus = lock.withLock {
        login?.let { return LoginStatus(it.driver.safeUrl() ?: url, it.closeAt) }
        val driver = connect()
        try {
            driver.get(url)
        } catch (e: WebDriverException) {
            runCatching { driver.quit() }
            throw FetchException("로그인 페이지를 열지 못함: ${e.firstLine()}", e)
        }
        val window = LoginWindow(driver, clock.instant().plus(duration))
        login = window
        Thread.ofVirtual().name("order-browser-login").start { keepAlive(window) }
        LoginStatus(driver.safeUrl() ?: url, window.closeAt)
    }

    fun closeLogin(): Boolean = lock.withLock {
        val window = login ?: return false
        login = null
        runCatching { window.driver.quit() }.onFailure { log.warn(it) { "order browser login quit failed" } }
        true
    }

    fun inspect(url: String, maxChars: Int = 4000): PageSnapshot = withDriver("페이지를 열지 못함") { driver ->
        driver.get(url)
        Thread.sleep(settings.settle)
        val text = driver.findElement(By.tagName("body")).text.orEmpty()
        PageSnapshot(
            url = driver.safeUrl() ?: url,
            title = driver.title.orEmpty(),
            text = text.take(maxChars),
            textLength = text.length,
            cookieNames = driver.manage().cookies.map { it.name }.sorted(),
            dataRequests = dataRequests(driver),
        )
    }

    fun get(pageUrl: String, apiUrl: String, maxChars: Int = 8000): ApiResponse = withDriver("데이터 주소를 부르지 못함") { driver ->
        driver.get(pageUrl)
        Thread.sleep(settings.settle)
        val result = (driver as JavascriptExecutor).executeAsyncScript(GET_SCRIPT, apiUrl) as? Map<*, *> ?: emptyMap<String, Any?>()
        val body = result["body"]?.toString().orEmpty()
        ApiResponse(
            status = (result["status"] as? Number)?.toInt() ?: 0,
            contentType = result["contentType"]?.toString().orEmpty(),
            body = body.take(maxChars),
            bodyLength = body.length,
        )
    }

    fun <T> session(block: (BrowserSession) -> T): T = withDriver("주문내역 브라우저 오류") { block(BrowserSession(it, settings.settle)) }

    private fun <T> withDriver(failure: String, block: (WebDriver) -> T): T {
        closeLogin()
        return lock.withLock {
            val driver = connect()
            try {
                block(driver)
            } catch (e: WebDriverException) {
                throw FetchException("$failure: ${e.firstLine()}", e)
            } finally {
                runCatching { driver.quit() }.onFailure { log.warn(it) { "order browser quit failed" } }
            }
        }
    }

    private fun dataRequests(driver: WebDriver): List<String> = runCatching {
        ((driver as JavascriptExecutor).executeScript(RESOURCES_SCRIPT) as? List<*>).orEmpty().filterIsInstance<String>()
    }.getOrDefault(emptyList()).distinct().take(MAX_REQUESTS)

    /** 세션 시간 제한에 닫히지 않도록 30초마다 건드리고, 시간이 되면 닫는다 */
    private fun keepAlive(window: LoginWindow) {
        while (login === window) {
            if (!clock.instant().isBefore(window.closeAt)) {
                lock.withLock { if (login === window) closeLogin() }
                return
            }
            if (window.driver.safeUrl() == null) {
                lock.withLock { if (login === window) login = null }
                return
            }
            Thread.sleep(KEEP_ALIVE)
        }
    }

    private fun connect(): WebDriver {
        val address = settings.url?.takeIf { it.isNotBlank() } ?: throw FetchException("주문내역 브라우저 주소(toy.crawl.order-browser.url)가 설정되지 않음")
        // 자동화 표시는 숨긴다 (판매처가 막는지 보는 게 목적)
        val options = ChromeOptions()
            .addArguments(
                "--user-data-dir=${settings.profileDir}",
                "--window-size=1280,900",
                "--lang=ko-KR",
                "--disable-blink-features=AutomationControlled",
            )
            .setExperimentalOption("excludeSwitches", listOf("enable-automation"))
            .setPageLoadTimeout(settings.pageLoadTimeout)
        return remoteDriver(address, options, settings.readTimeout, "주문내역 브라우저에 연결하지 못함")
    }

    private fun WebDriver.safeUrl(): String? = runCatching { currentUrl }.getOrNull()

    private class LoginWindow(val driver: WebDriver, val closeAt: Instant)

    companion object {
        private val KEEP_ALIVE: Duration = Duration.ofSeconds(30)
        private const val MAX_REQUESTS = 100

        private const val RESOURCES_SCRIPT =
            "return performance.getEntriesByType('resource')" +
                ".filter(e => e.initiatorType === 'xmlhttprequest' || e.initiatorType === 'fetch').map(e => e.name);"

        private const val GET_SCRIPT = """
            const done = arguments[arguments.length - 1];
            fetch(arguments[0], { method: 'GET', credentials: 'include', headers: { 'Accept': 'application/json, text/plain, */*' } })
              .then(r => r.text().then(body => done({ status: r.status, contentType: r.headers.get('content-type') || '', body })))
              .catch(e => done({ status: 0, contentType: '', body: String(e) }));
        """
    }
}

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
