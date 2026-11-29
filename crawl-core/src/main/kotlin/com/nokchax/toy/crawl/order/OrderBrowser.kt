package com.nokchax.toy.crawl.order

import com.nokchax.toy.crawl.config.CrawlProperties
import com.nokchax.toy.crawl.fetch.FetchException
import io.github.oshai.kotlinlogging.KotlinLogging
import org.openqa.selenium.By
import org.openqa.selenium.JavascriptExecutor
import org.openqa.selenium.WebDriver
import org.openqa.selenium.WebDriverException
import org.openqa.selenium.chrome.ChromeOptions
import org.openqa.selenium.remote.RemoteWebDriver
import org.openqa.selenium.remote.http.ClientConfig
import org.springframework.stereotype.Component
import java.net.URI
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 주문내역 수집용 브라우저 (7단계). 로그인 쿠키가 남는 프로필로 연다.
 * - 로그인 창: 사람이 화면 보기(noVNC)로 직접 로그인하도록 브라우저를 몇 분 열어 둔다. 비밀번호는 어디에도 저장하지 않는다.
 * - 페이지 보기: 같은 프로필로 페이지를 열어 주소 · 제목 · 본문 글자를 돌려준다 (판매처가 자동화 브라우저를 막는지 확인).
 * 같은 프로필은 한 번에 하나의 브라우저만 쓸 수 있으므로 세션은 하나씩만 연다.
 */
@Component
class OrderBrowser(
    properties: CrawlProperties,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}
    private val settings = properties.orderBrowser
    private val lock = ReentrantLock()

    /** 열려 있는 로그인 창과 닫을 시각 */
    @Volatile
    private var login: LoginWindow? = null

    val enabled: Boolean get() = !settings.url.isNullOrBlank()

    /** 로그인 창을 연다. 열려 있으면 그 창을 쓴다. duration 이 지나거나 closeLogin 하면 닫는다 (쿠키는 프로필에 남는다) */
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

    /** 프로필로 페이지를 열고 주소 · 제목 · 본문 글자를 읽는다. 로그인 창이 열려 있으면 그 창을 닫은 뒤 연다 */
    fun inspect(url: String, maxChars: Int = 4000): PageSnapshot {
        closeLogin()
        return lock.withLock {
            val driver = connect()
            try {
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
            } catch (e: WebDriverException) {
                throw FetchException("페이지를 열지 못함: ${e.firstLine()}", e)
            } finally {
                runCatching { driver.quit() }.onFailure { log.warn(it) { "order browser quit failed" } }
            }
        }
    }

    /**
     * pageUrl 을 연 뒤 그 페이지 안에서 apiUrl 을 GET 으로 부른다 (로그인 쿠키 포함). 페이지가 부르는 데이터 주소를 읽어 보는 용도.
     * GET 만 한다: 결제 · 송금 같은 동작은 하지 않는다.
     */
    fun get(pageUrl: String, apiUrl: String, maxChars: Int = 8000): ApiResponse {
        closeLogin()
        return lock.withLock {
            val driver = connect()
            try {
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
            } catch (e: WebDriverException) {
                throw FetchException("데이터 주소를 부르지 못함: ${e.firstLine()}", e)
            } finally {
                runCatching { driver.quit() }.onFailure { log.warn(it) { "order browser quit failed" } }
            }
        }
    }

    /** 수집기용: 프로필로 세션 하나를 열어 block 을 실행하고 닫는다. 로그인 창이 열려 있으면 먼저 닫는다 */
    fun <T> session(block: (BrowserSession) -> T): T {
        closeLogin()
        return lock.withLock {
            val driver = connect()
            try {
                block(BrowserSession(driver, settings.settle))
            } catch (e: WebDriverException) {
                throw FetchException("주문내역 브라우저 오류: ${e.firstLine()}", e)
            } finally {
                runCatching { driver.quit() }.onFailure { log.warn(it) { "order browser quit failed" } }
            }
        }
    }

    /** 페이지가 부른 데이터 요청(XHR · fetch) 주소 */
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
        // 화면 보기로 로그인해야 하므로 headless 가 아니다. 자동화 표시는 숨긴다 (판매처가 막는지 보는 게 목적)
        val options = ChromeOptions()
            .addArguments(
                "--user-data-dir=${settings.profileDir}",
                "--window-size=1280,900",
                "--lang=ko-KR",
                "--disable-blink-features=AutomationControlled",
            )
            .setExperimentalOption("excludeSwitches", listOf("enable-automation"))
            .setPageLoadTimeout(settings.pageLoadTimeout)
        val config = ClientConfig.defaultConfig().baseUri(URI(address)).readTimeout(settings.readTimeout)
        return try {
            RemoteWebDriver.builder().oneOf(options).config(config).build()
        } catch (e: WebDriverException) {
            throw FetchException("주문내역 브라우저에 연결하지 못함: ${e.firstLine()}", e)
        }
    }

    private fun WebDriver.safeUrl(): String? = runCatching { currentUrl }.getOrNull()

    private fun WebDriverException.firstLine() = rawMessage?.lineSequence()?.firstOrNull() ?: javaClass.simpleName

    private class LoginWindow(val driver: WebDriver, val closeAt: Instant)

    companion object {
        private val KEEP_ALIVE: Duration = Duration.ofSeconds(30)
        private const val MAX_REQUESTS = 100

        private const val RESOURCES_SCRIPT =
            "return performance.getEntriesByType('resource')" +
                ".filter(e => e.initiatorType === 'xmlhttprequest' || e.initiatorType === 'fetch').map(e => e.name);"

        /** executeAsyncScript: 마지막 인자가 끝났을 때 부르는 콜백 */
        private const val GET_SCRIPT = """
            const done = arguments[arguments.length - 1];
            fetch(arguments[0], { method: 'GET', credentials: 'include', headers: { 'Accept': 'application/json, text/plain, */*' } })
              .then(r => r.text().then(body => done({ status: r.status, contentType: r.headers.get('content-type') || '', body })))
              .catch(e => done({ status: 0, contentType: '', body: String(e) }));
        """
    }
}

/** 열려 있는 브라우저 세션 하나 (수집기가 페이지를 열고 그 안에서 스크립트를 돌린다) */
class BrowserSession(
    private val driver: WebDriver,
    private val settle: Duration,
) {
    val url: String get() = runCatching { driver.currentUrl }.getOrNull().orEmpty()

    /** 페이지를 열고 스크립트가 내용을 채울 때까지 잠깐 기다린다 */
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

/** cookieNames: 로그인됐는지 보는 단서 (값은 돌려주지 않는다) */
data class PageSnapshot(
    val url: String,
    val title: String,
    val text: String,
    val textLength: Int,
    val cookieNames: List<String>,
    /** 페이지가 부른 데이터 요청 주소 (수집기가 읽을 데이터를 찾는 데 쓴다) */
    val dataRequests: List<String> = emptyList(),
)
