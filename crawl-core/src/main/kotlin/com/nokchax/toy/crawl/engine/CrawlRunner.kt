package com.nokchax.toy.crawl.engine

import com.nokchax.toy.common.domain.crawl.CrawlRepository
import com.nokchax.toy.common.domain.crawl.CrawlStatus
import com.nokchax.toy.common.domain.crawl.FetchMethod
import com.nokchax.toy.common.domain.crawl.SelectorType
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.elapsedMs
import com.nokchax.toy.common.logging.withLogFields
import com.nokchax.toy.crawl.extract.ExtractedItem
import com.nokchax.toy.crawl.extract.Extractor
import com.nokchax.toy.crawl.fetch.FetchException
import com.nokchax.toy.crawl.fetch.FetchRequest
import com.nokchax.toy.crawl.fetch.Fetcher
import com.nokchax.toy.crawl.fetch.WaitFor
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.ZonedDateTime

@Component
class CrawlRunner(
    private val crawlRepository: CrawlRepository,
    private val fetcher: Fetcher,
    private val extractor: Extractor,
    private val recorder: CrawlResultRecorder,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}

    fun run(crawlId: Long): CrawlRunResult = withLogFields(LogFields.CRAWL_ID to crawlId) {
        val crawl = crawlRepository.findWithPageById(crawlId)
            ?: return@withLogFields CrawlRunResult(CrawlStatus.FAILURE, error = "크롤이 없다옹")
        val startedAt = ZonedDateTime.now(clock)
        val started = System.nanoTime()
        log.info { "크롤 시작 (${crawl.fetchMethod})" }

        val error = try {
            val items = items(crawl.page.url, crawl.selector, crawl.selectorType, crawl.fetchMethod)
            if (items.isNotEmpty()) {
                return@withLogFields recorder.recordSuccess(crawl, items, startedAt)
                    .also { log.info { "크롤 성공: 항목 ${it.itemCount}개, 알림 ${it.notifiedCount}개, ${elapsedMs(started)}ms" } }
            }
            "selector 에 걸리는 항목이 없음 (페이지 구조가 바뀌었을 수 있음)"
        } catch (e: FetchException) {
            e.message ?: "페이지를 가져오지 못함"
        } catch (e: BotException) {
            e.message ?: "크롤 설정 오류"
        } catch (e: Exception) {
            log.error(e) { "크롤 중 예상 못 한 오류" }
            "${e.javaClass.simpleName}: ${e.message}"
        }

        log.warn { "크롤 실패 (${elapsedMs(started)}ms): $error" }
        recorder.recordFailure(crawl, startedAt, error)
    }

    fun items(url: String, selector: String, selectorType: SelectorType, fetchMethod: FetchMethod): List<ExtractedItem> {
        val page = fetcher.fetch(FetchRequest(url, fetchMethod, WaitFor(selector, selectorType)))
        return extractor.extract(page.html, page.finalUrl, selector, selectorType)
    }
}
