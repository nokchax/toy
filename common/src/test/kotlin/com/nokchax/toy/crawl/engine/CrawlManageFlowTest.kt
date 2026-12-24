package com.nokchax.toy.crawl.engine

import com.nokchax.toy.common.domain.crawl.*
import com.nokchax.toy.common.domain.notification.NotificationRepository
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.crawl.CrawlCleaner
import com.nokchax.toy.crawl.FakeFetcher
import com.nokchax.toy.crawl.FakeFetcherConfig
import com.nokchax.toy.crawl.service.CrawlRegistrationService
import com.nokchax.toy.crawl.service.CrawlService
import com.nokchax.toy.crawl.service.RegisterCrawl
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import

/** 크롤을 등록하고 가져오는 방법을 바꾼다 */
@SpringBootTest
@Import(FakeFetcherConfig::class)
class CrawlManageFlowTest(
    @Autowired private val crawlService: CrawlService,
    @Autowired private val registrationService: CrawlRegistrationService,
    @Autowired private val runner: CrawlRunner,
    @Autowired private val fetcher: FakeFetcher,
    @Autowired private val pageRepository: PageRepository,
    @Autowired private val crawlRepository: CrawlRepository,
    @Autowired private val itemRepository: CrawlItemRepository,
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
        fetcher.requests.clear()
    }

    @Test
    @DisplayName("등록하면 지금 보이는 항목을 기준값으로 저장하고 알림은 보내지 않는다")
    fun registerSavesBaseline() {
        fetcher.page(url, board("마우스 특가", "키보드 할인"))

        val crawl = register()

        assertThat(itemRepository.countByCrawlId(crawl.id)).isEqualTo(2)
        assertThat(notificationRepository.count()).isZero()
        assertThat(crawl.nextRunAt).isNotNull()
        assertThat(crawl.lastRunAt).isNotNull()
    }

    @Test
    @DisplayName("DB 에 직접 넣은 크롤도 첫 실행은 기준값만 저장한다")
    fun firstRunIsBaseline() {
        fetcher.page(url, board("a", "b", "c"))
        val page = pageRepository.save(Page(url))
        val crawl = crawlRepository.save(Crawl(page, chatId, "direct", "ul.list li a", cron = "0 */10 * * * *"))

        val result = runner.run(crawl.id)

        assertThat(result.status).isEqualTo(CrawlStatus.SUCCESS)
        assertThat(result.notifiedCount).isZero()
        assertThat(itemRepository.countByCrawlId(crawl.id)).isEqualTo(3)
    }

    @Test
    @DisplayName("다른 채팅의 크롤은 보이지 않는다")
    fun ownership() {
        fetcher.page(url, board("a"))
        val crawl = register()

        assertThat(crawlService.list(999L)).isEmpty()
        assertThatThrownBy { crawlService.get(999L, crawl.id) }.isInstanceOf(BotException::class.java)
    }

    @Test
    @DisplayName("가져오는 방법을 지정하지 않으면 HTTP, 지정하면 그 방법으로 등록 · 실행한다")
    fun fetchMethodOnRegister() {
        fetcher.page(url, board("a"))

        val default = register()
        val browser = registrationService.register(RegisterCrawl(chatId, "브라우저", url, "ul.list li a", fetchMethod = FetchMethod.BROWSER)).crawl
        runner.run(browser.id)

        assertThat(default.fetchMethod).isEqualTo(FetchMethod.HTTP)
        assertThat(browser.fetchMethod).isEqualTo(FetchMethod.BROWSER)
        assertThat(fetcher.requests.map { it.method }).containsExactly(FetchMethod.HTTP, FetchMethod.BROWSER, FetchMethod.BROWSER)
        assertThat(fetcher.requests.last().waitFor?.selector).isEqualTo("ul.list li a")
    }

    @Test
    @DisplayName("가져오는 방법을 바꾸면 그 방법으로 다시 가져와 기준값을 잡아서, 원래 있던 항목은 알리지 않는다")
    fun changeFetchMethodRebaselines() {
        fetcher.page(url, board("a"))
        val crawl = register()

        fetcher.page(url, board("b", "a"))
        val changed = crawlService.changeFetchMethod(chatId, crawl.id, FetchMethod.BROWSER)

        assertThat(changed.fetchMethod).isEqualTo(FetchMethod.BROWSER)
        assertThat(fetcher.requests.last().method).isEqualTo(FetchMethod.BROWSER)
        assertThat(itemRepository.countByCrawlId(crawl.id)).isEqualTo(2)
        assertThat(runner.run(crawl.id).notifiedCount).isZero()

        fetcher.page(url, board("c", "b", "a"))
        assertThat(runner.run(crawl.id).notifiedCount).isEqualTo(1)
    }

    @Test
    @DisplayName("바꾼 방법으로 가져오지 못하면 바꾸지 않는다")
    fun changeFetchMethodFails() {
        fetcher.page(url, board("a"))
        val crawl = register()

        fetcher.fail(url, "브라우저에 연결하지 못함")

        assertThatThrownBy { crawlService.changeFetchMethod(chatId, crawl.id, FetchMethod.BROWSER) }
            .isInstanceOf(BotException::class.java).hasMessageContaining("브라우저에 연결하지 못함")
        assertThat(crawlService.get(chatId, crawl.id).fetchMethod).isEqualTo(FetchMethod.HTTP)
    }

    @Test
    @DisplayName("등록할 때 selector 에 걸리는 게 없으면 등록하지 않는다")
    fun registerRequiresItems() {
        fetcher.page(url, "<div>empty</div>")

        assertThatThrownBy { register() }.isInstanceOf(BotException::class.java).hasMessageContaining("항목이 없다옹")
        assertThat(crawlRepository.count()).isZero()
    }
}
