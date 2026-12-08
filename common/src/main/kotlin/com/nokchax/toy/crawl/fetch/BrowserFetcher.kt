package com.nokchax.toy.crawl.fetch

import com.nokchax.toy.common.domain.crawl.SelectorType
import com.nokchax.toy.crawl.config.CrawlProperties
import io.github.oshai.kotlinlogging.KotlinLogging
import org.openqa.selenium.By
import org.openqa.selenium.Capabilities
import org.openqa.selenium.InvalidSelectorException
import org.openqa.selenium.TimeoutException
import org.openqa.selenium.WebDriver
import org.openqa.selenium.WebDriverException
import org.openqa.selenium.chrome.ChromeOptions
import org.openqa.selenium.remote.RemoteWebDriver
import org.openqa.selenium.remote.http.ClientConfig
import org.openqa.selenium.support.ui.ExpectedConditions
import org.openqa.selenium.support.ui.WebDriverWait
import org.springframework.stereotype.Component
import java.net.URI
import java.time.Duration

@Component
class BrowserFetcher(
    private val properties: CrawlProperties,
) {
    private val log = KotlinLogging.logger {}

    fun fetch(url: String, waitFor: WaitFor?): FetchedPage {
        val driver = connect()
        try {
            driver.get(url)
            waitFor?.let { tryWaitUntilPresent(driver, it) }
            return FetchedPage(driver.currentUrl ?: url, driver.pageSource.orEmpty())
        } catch (e: TimeoutException) {
            throw FetchException("브라우저 페이지 로딩 시간 초과 (${properties.browser.pageLoadTimeout.seconds}초)", e)
        } catch (e: WebDriverException) {
            throw FetchException("브라우저 오류: ${e.firstLine()}", e)
        } finally {
            runCatching { driver.quit() }.onFailure { log.warn(it) { "browser session quit failed" } }
        }
    }

    private fun connect(): WebDriver {
        val address = properties.browser.url?.takeIf { it.isNotBlank() }
            ?: throw FetchException("브라우저 주소(toy.crawl.browser.url)가 설정되지 않음")
        val options = ChromeOptions()
            .addArguments("--headless=new", "--window-size=1366,2000")
            .setPageLoadTimeout(properties.browser.pageLoadTimeout)
        return remoteDriver(address, options, properties.browser.readTimeout, "브라우저에 연결하지 못함")
    }

    private fun tryWaitUntilPresent(driver: WebDriver, waitFor: WaitFor) {
        val by = when (waitFor.selectorType) {
            SelectorType.CSS -> By.cssSelector(waitFor.selector)
            SelectorType.XPATH -> By.xpath(waitFor.selector)
        }
        try {
            WebDriverWait(driver, properties.browser.waitTimeout).until(ExpectedConditions.presenceOfElementLocated(by))
        } catch (_: TimeoutException) {
            log.debug { "wait timeout: ${waitFor.selector}" }
        } catch (_: InvalidSelectorException) {
            // Jsoup 전용 문법(:contains 등)은 브라우저가 모른다. 기다리지 않고 진행한다
            log.debug { "browser cannot use selector: ${waitFor.selector}" }
        }
    }
}

internal fun remoteDriver(address: String, options: Capabilities, readTimeout: Duration, failure: String): WebDriver = try {
    RemoteWebDriver.builder().oneOf(options).config(ClientConfig.defaultConfig().baseUri(URI(address)).readTimeout(readTimeout)).build()
} catch (e: WebDriverException) {
    throw FetchException("$failure: ${e.firstLine()}", e)
}

/** Selenium 오류의 첫 줄 (뒤는 긴 진단 정보). 없으면 예외 이름 */
internal fun WebDriverException.firstLine(): String = rawMessage?.lineSequence()?.firstOrNull() ?: javaClass.simpleName
