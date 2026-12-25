package com.nokchax.toy.crawl.engine

import com.nokchax.toy.common.domain.crawl.*
import com.nokchax.toy.common.domain.notification.NotificationRepository
import com.nokchax.toy.crawl.CrawlCleaner
import com.nokchax.toy.crawl.FakeFetcher
import com.nokchax.toy.crawl.FakeFetcherConfig
import com.nokchax.toy.crawl.service.CrawlRegistrationService
import com.nokchax.toy.crawl.service.CrawlService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import

/** 크롤 실패를 기록하고, 이어지면 끈다 */
@SpringBootTest
@Import(FakeFetcherConfig::class)
class CrawlFailureFlowTest(
    @Autowired private val crawlService: CrawlService,
    @Autowired private val registrationService: CrawlRegistrationService,
    @Autowired private val runner: CrawlRunner,
    @Autowired private val fetcher: FakeFetcher,
    @Autowired private val crawlRepository: CrawlRepository,
    @Autowired private val historyRepository: CrawlHistoryRepository,
    @Autowired private val notificationRepository: NotificationRepository,
    @Autowired private val crawlCleaner: CrawlCleaner,
) {
    private val url = "https://shop.example.com/hotdeal"
    private val chatId = 100L

    private fun register() = registrationService.registerBoard(chatId, url)

    @BeforeEach
    fun clean() {
        notificationRepository.deleteAll()
        crawlCleaner.clear()
    }

    @Test
    @DisplayName("연속 5번 실패하면 크롤을 끄고 알림을 남긴다. 성공하면 실패 횟수는 초기화된다")
    fun failures() {
        fetcher.page(url, board("a"))
        val crawl = register()

        fetcher.fail(url, "HTTP 503")
        repeat(4) { runner.run(crawl.id) }
        assertThat(crawlRepository.findFailCount(crawl.id)).isEqualTo(4)
        assertThat(notificationRepository.count()).isZero()

        val fifth = runner.run(crawl.id)
        assertThat(fifth.disabled).isTrue()
        assertThat(crawlService.get(chatId, crawl.id).active).isFalse()
        assertThat(notificationRepository.findAll().single().body).contains("5번 연속 실패", "HTTP 503")

        fetcher.page(url, board("a"))
        crawlService.setActive(chatId, crawl.id, true)
        runner.run(crawl.id)
        assertThat(crawlRepository.findFailCount(crawl.id)).isZero()
        assertThat(historyRepository.findTop10ByCrawlIdOrderByIdDesc(crawl.id).first().status).isEqualTo(CrawlStatus.SUCCESS)
    }

    @Test
    @DisplayName("selector 에 아무것도 안 걸리면 실패로 기록한다 (페이지 구조 변경 감지)")
    fun emptyResultIsFailure() {
        fetcher.page(url, board("a"))
        val crawl = register()

        fetcher.page(url, "<div>개편된 페이지</div>")

        assertThat(runner.run(crawl.id).status).isEqualTo(CrawlStatus.FAILURE)
    }
}
