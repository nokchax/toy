package com.nokchax.toy.crawl.engine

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
import java.time.ZonedDateTime

/** 실행할 때가 된 크롤을 선점한다 */
@SpringBootTest
@Import(FakeFetcherConfig::class)
class CrawlClaimFlowTest(
    @Autowired private val crawlService: CrawlService,
    @Autowired private val registrationService: CrawlRegistrationService,
    @Autowired private val claimer: CrawlClaimer,
    @Autowired private val fetcher: FakeFetcher,
    @Autowired private val crawlCleaner: CrawlCleaner,
) {
    private val url = "https://shop.example.com/hotdeal"
    private val chatId = 100L

    private fun register() = registrationService.registerBoard(chatId, url)

    @BeforeEach
    fun clean() = crawlCleaner.clear()

    @Test
    @DisplayName("실행할 때가 된 크롤은 한 번만 선점된다")
    fun claimOnce() {
        fetcher.page(url, board("a"))
        val crawl = register()
        val later = crawl.nextRunAt!!.plusSeconds(1)

        assertThat(claimer.claimDue(later)).containsExactly(crawl.id)
        assertThat(claimer.claimDue(later)).isEmpty()
        assertThat(claimer.claimDue(crawl.nextRunAt.minusSeconds(1))).isEmpty()
    }

    @Test
    @DisplayName("꺼진 크롤은 선점하지 않는다")
    fun inactiveNotClaimed() {
        fetcher.page(url, board("a"))
        val crawl = register()
        crawlService.setActive(chatId, crawl.id, false)

        assertThat(claimer.claimDue(ZonedDateTime.now().plusDays(1))).isEmpty()
    }
}
