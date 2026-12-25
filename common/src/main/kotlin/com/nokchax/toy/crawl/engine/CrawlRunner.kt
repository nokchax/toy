package com.nokchax.toy.crawl.engine

import com.nokchax.toy.common.domain.crawl.Crawl
import com.nokchax.toy.common.domain.crawl.CrawlRepository
import com.nokchax.toy.common.domain.crawl.CrawlStatus
import com.nokchax.toy.common.domain.crawl.FetchMethod
import com.nokchax.toy.common.domain.crawl.SelectorType
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.now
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
        val startedAt = clock.now()
        val started = System.nanoTime()
        log.info { "크롤 시작 (${crawl.fetchMethod})" }

        try {
            recorder.recordSuccess(crawl, itemsOf(crawl), startedAt)
                .also { log.info { "크롤 성공: 항목 ${it.itemCount}개, 알림 ${it.notifiedCount}개, ${elapsedMs(started)}ms" } }
        } catch (e: Exception) {
            val reason = failureReason(e)
            log.warn { "크롤 실패 (${elapsedMs(started)}ms): $reason" }
            recorder.recordFailure(crawl, startedAt, reason)
        }
    }

    fun items(url: String, selector: String, selectorType: SelectorType, fetchMethod: FetchMethod): List<ExtractedItem> {
        val page = fetcher.fetch(FetchRequest(url, fetchMethod, WaitFor(selector, selectorType)))
        return extractor.extract(page.html, page.finalUrl, selector, selectorType)
    }

    /** 걸리는 항목이 하나도 없으면 실패로 본다 */
    private fun itemsOf(crawl: Crawl): List<ExtractedItem> = items(crawl.page.url, crawl.selector, crawl.selectorType, crawl.fetchMethod)
        .ifEmpty { botError("selector 에 걸리는 항목이 없음 (페이지 구조가 바뀌었을 수 있음)") }

    private fun failureReason(e: Exception): String = when (e) {
        is FetchException -> e.message ?: "페이지를 가져오지 못함"

        is BotException -> e.message ?: "크롤 설정 오류"

        else -> {
            log.error(e) { "크롤 중 예상 못 한 오류" }
            "${e.javaClass.simpleName}: ${e.message}"
        }
    }
}
