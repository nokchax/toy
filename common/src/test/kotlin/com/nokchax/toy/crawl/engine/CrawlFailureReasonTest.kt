package com.nokchax.toy.crawl.engine

import com.nokchax.toy.common.domain.crawl.CrawlHistoryRepository
import com.nokchax.toy.common.domain.crawl.CrawlStatus
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.crawl.CrawlCleaner
import com.nokchax.toy.crawl.FakeFetcher
import com.nokchax.toy.crawl.FakeFetcherConfig
import com.nokchax.toy.crawl.service.CrawlRegistrationService
import com.nokchax.toy.crawl.service.RegisterCrawl
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import

@SpringBootTest
@Import(FakeFetcherConfig::class)
class CrawlFailureReasonTest(
    @Autowired private val registrationService: CrawlRegistrationService,
    @Autowired private val runner: CrawlRunner,
    @Autowired private val fetcher: FakeFetcher,
    @Autowired private val historyRepository: CrawlHistoryRepository,
    @Autowired private val crawlCleaner: CrawlCleaner,
) {
    private val url = "https://shop.example.com/failure"

    @BeforeEach
    fun clean() = crawlCleaner.clear()

    @Test
    fun `실패한 이유를 결과와 실행 기록에 남긴다`() {
        fetcher.page(url, "<p>a</p>")
        val crawl = registrationService.register(RegisterCrawl(100, "실패", url, "p")).crawl

        fun errorOf(breakPage: () -> Unit): String? {
            breakPage()
            val result = runner.run(crawl.id)
            val history = historyRepository.findTop10ByCrawlIdOrderByIdDesc(crawl.id).first()
            assertThat(result.status).isEqualTo(CrawlStatus.FAILURE)
            assertThat(history.status to history.error).isEqualTo(CrawlStatus.FAILURE to result.error)
            return result.error
        }

        assertThat(errorOf { fetcher.page(url, "<div>개편</div>") }).isEqualTo("selector 에 걸리는 항목이 없음 (페이지 구조가 바뀌었을 수 있음)")
        assertThat(errorOf { fetcher.fail(url, "HTTP 503") }).isEqualTo("HTTP 503")
        assertThat(errorOf { fetcher.fail(url, BotException("selector 문법이 잘못됐다옹")) }).isEqualTo("selector 문법이 잘못됐다옹")
        assertThat(errorOf { fetcher.fail(url, IllegalStateException("뜻밖")) }).isEqualTo("IllegalStateException: 뜻밖")
    }

    @Test
    fun `없는 크롤은 실행 기록 없이 실패로 답한다`() {
        assertThat(runner.run(999_999)).isEqualTo(CrawlRunResult(CrawlStatus.FAILURE, error = "크롤이 없다옹"))
        assertThat(historyRepository.count()).isZero()
    }
}
