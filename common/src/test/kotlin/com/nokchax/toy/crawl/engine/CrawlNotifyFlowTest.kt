package com.nokchax.toy.crawl.engine

import com.nokchax.toy.common.domain.crawl.*
import com.nokchax.toy.common.domain.notification.NotificationRepository
import com.nokchax.toy.crawl.CrawlCleaner
import com.nokchax.toy.crawl.FakeFetcher
import com.nokchax.toy.crawl.FakeFetcherConfig
import com.nokchax.toy.crawl.service.CrawlRegistrationService
import com.nokchax.toy.crawl.service.CrawlService
import com.nokchax.toy.crawl.service.RegisterCrawl
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import

/** 새 항목과 바뀐 값을 알린다 */
@SpringBootTest
@Import(FakeFetcherConfig::class)
class CrawlNotifyFlowTest(
    @Autowired private val crawlService: CrawlService,
    @Autowired private val registrationService: CrawlRegistrationService,
    @Autowired private val runner: CrawlRunner,
    @Autowired private val fetcher: FakeFetcher,
    @Autowired private val notificationRepository: NotificationRepository,
    @Autowired private val crawlCleaner: CrawlCleaner,
) {
    private val url = "https://shop.example.com/hotdeal"
    private val chatId = 100L

    private fun register(mode: NotifyMode = NotifyMode.NEW_ITEMS) = registrationService.registerBoard(chatId, url, mode)

    @BeforeEach
    fun clean() {
        notificationRepository.deleteAll()
        crawlCleaner.clear()
    }

    @Test
    @DisplayName("새 글 중 필터를 통과한 것만 알림 큐에 들어가고, 같은 글은 다시 알리지 않는다")
    fun newItemsWithFilter() {
        fetcher.page(url, board("마우스 특가", "키보드 할인"))
        val crawl = register()
        crawlService.addFilter(chatId, crawl.id, FilterOp.CONTAINS, "특가")

        fetcher.page(url, board("모니터 특가", "충전기 할인", "마우스 특가", "키보드 할인"))
        val first = runner.run(crawl.id)

        assertThat(first.status).isEqualTo(CrawlStatus.SUCCESS)
        assertThat(first.notifiedCount).isEqualTo(1)
        val message = notificationRepository.findAll().single()
        assertThat(message.chatId).isEqualTo(chatId)
        assertThat(message.body).contains("모니터 특가", "https://shop.example.com/p/4").doesNotContain("충전기", "마우스")

        val second = runner.run(crawl.id)
        assertThat(second.notifiedCount).isZero()
        assertThat(notificationRepository.count()).isEqualTo(1)
    }

    @Test
    @DisplayName("필터에 걸러진 글도 이미 본 글로 저장해서, 필터를 바꿔도 예전 글이 쏟아지지 않는다")
    fun filteredItemsAreAlsoSeen() {
        fetcher.page(url, board("키보드 할인"))
        val crawl = register()
        crawlService.addFilter(chatId, crawl.id, FilterOp.CONTAINS, "특가")

        fetcher.page(url, board("충전기 할인", "키보드 할인"))
        runner.run(crawl.id)
        crawlService.removeFilter(chatId, crawl.id, 1)

        assertThat(runner.run(crawl.id).notifiedCount).isZero()
    }

    @Test
    @DisplayName("CHANGED 모드는 결과가 바뀔 때만 알린다")
    fun changedMode() {
        fetcher.page(url, board("재고 없음"))
        val crawl = register(NotifyMode.CHANGED)

        assertThat(runner.run(crawl.id).notifiedCount).isZero()

        fetcher.page(url, board("재고 있음"))
        assertThat(runner.run(crawl.id).notifiedCount).isEqualTo(1)
        assertThat(notificationRepository.findAll().single().body)
            .contains("값이 바뀌었다옹", "이전: 재고 없음", "현재: 재고 있음")
    }

    @Test
    @DisplayName("CHANGED 모드 가격 변동: 이전 값, 현재 값, 변동폭을 알린다")
    fun changedPrice() {
        val price = { visible: String -> "<div class=\"price_real\"><div style=\"display:none;\">0</div>$visible<span>원</span></div>" }
        fetcher.page(url, price("2,249,000"))
        val crawl = registrationService.register(
            RegisterCrawl(chatId, "5070ti", url, "div.price_real", cron = "30m", notifyMode = NotifyMode.CHANGED),
        ).crawl

        fetcher.page(url, price("2,204,000"))
        runner.run(crawl.id)

        assertThat(notificationRepository.findAll().single().body)
            .contains("이전: 2,249,000원", "현재: 2,204,000원", "변동: -45,000 (-2.0%)")

        runner.run(crawl.id)
        fetcher.page(url, price("2,300,000"))
        runner.run(crawl.id)
        assertThat(notificationRepository.findAll().map { it.body }).hasSize(2)
            .last().asString().contains("이전: 2,204,000원", "변동: +96,000 (+4.4%)")
    }

    @Test
    @DisplayName("CHANGED 모드 목록: 추가된 항목과 사라진 항목을 알린다")
    fun changedList() {
        fetcher.page(url, board("a", "b", "c"))
        val crawl = register(NotifyMode.CHANGED)

        fetcher.page(url, board("d", "a", "b"))
        runner.run(crawl.id)

        assertThat(notificationRepository.findAll().single().body)
            .contains("추가 1 · 사라짐 1", "+ d", "- c")
            .doesNotContain("+ a", "- a")
    }

    @Test
    @DisplayName("CHANGED 모드 목록: 결과가 길어도 원래 있던 항목을 추가됐다고 하지 않는다")
    fun changedLongList() {
        val titles = (1..40).map { "${it}번 글 ".padEnd(150, '가') }.toTypedArray()
        fetcher.page(url, board(*titles))
        val crawl = register(NotifyMode.CHANGED)

        fetcher.page(url, board("새 글", *titles))
        runner.run(crawl.id)

        assertThat(notificationRepository.findAll().single().body)
            .contains("추가 1 · 사라짐 0", "+ 새 글")
            .doesNotContain("번 글")
    }
}
