package com.nokchax.toy.crawl.engine

import com.nokchax.toy.common.domain.crawl.*
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.crawl.FakeFetcher
import com.nokchax.toy.crawl.FakeFetcherConfig
import com.nokchax.toy.crawl.service.CrawlRegistrationService
import com.nokchax.toy.crawl.service.CrawlService
import com.nokchax.toy.crawl.service.CrawlValueService
import com.nokchax.toy.crawl.service.RegisterCrawl
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import java.math.BigDecimal
import java.time.ZonedDateTime

@SpringBootTest
@Import(FakeFetcherConfig::class)
class CrawlValueFlowTest(
    @Autowired private val crawlService: CrawlService,
    @Autowired private val registrationService: CrawlRegistrationService,
    @Autowired private val valueService: CrawlValueService,
    @Autowired private val runner: CrawlRunner,
    @Autowired private val fetcher: FakeFetcher,
    @Autowired private val pageRepository: PageRepository,
    @Autowired private val crawlRepository: CrawlRepository,
    @Autowired private val valueRepository: CrawlValueRepository,
) {
    private val url = "https://shop.example.com/gpu"
    private val chatId = 200L

    private fun price(text: String) = "<div class=\"price\">$text</div>"

    private fun register() = registrationService.register(RegisterCrawl(chatId, "gpu", url, "div.price", notifyMode = NotifyMode.CHANGED)).crawl

    private fun values(id: Long) = valueService.values(chatId, id).map { it.value }

    @BeforeEach
    fun clean() {
        valueRepository.deleteAll()
        crawlRepository.deleteAll()
        pageRepository.deleteAll()
    }

    @Test
    @DisplayName("켜지 않은 크롤은 값을 저장하지 않는다")
    fun offByDefault() {
        fetcher.page(url, price("2,249,000원"))
        val crawl = register()

        runner.run(crawl.id)

        assertThat(crawl.trackValue).isFalse()
        assertThat(valueRepository.count()).isZero()
    }

    @Test
    @DisplayName("켜면 지금 값을 첫 값으로 저장하고, 실행마다 값이 그대로여도 저장한다")
    fun trackEveryRun() {
        fetcher.page(url, price("2,249,000원"))
        val crawl = register()

        val tracked = valueService.changeTrackValue(chatId, crawl.id, true)
        assertThat(tracked.crawl.trackValue).isTrue()
        assertThat(tracked.value!!.value).isEqualByComparingTo("2249000")

        runner.run(crawl.id)
        fetcher.page(url, price("2,190,000원"))
        val result = runner.run(crawl.id)

        assertThat(result.value).isEqualByComparingTo("2190000")
        assertThat(values(crawl.id)).containsExactly(BigDecimal("2249000.00"), BigDecimal("2249000.00"), BigDecimal("2190000.00"))
    }

    @Test
    @DisplayName("숫자가 없으면 원문만 저장하고, 크롤은 성공으로 처리한다")
    fun soldOut() {
        fetcher.page(url, price("2,249,000원"))
        val crawl = register()
        valueService.changeTrackValue(chatId, crawl.id, true)

        fetcher.page(url, price("품절"))
        val result = runner.run(crawl.id)

        assertThat(result.status).isEqualTo(CrawlStatus.SUCCESS)
        val last = valueService.values(chatId, crawl.id).last()
        assertThat(last.value).isNull()
        assertThat(last.rawText).isEqualTo("품절")
    }

    @Test
    @DisplayName("크롤이 실패하면 값을 저장하지 않는다")
    fun failureSavesNothing() {
        fetcher.page(url, price("2,249,000원"))
        val crawl = register()
        valueService.changeTrackValue(chatId, crawl.id, true)

        fetcher.fail(url, "HTTP 430")
        runner.run(crawl.id)

        assertThat(values(crawl.id)).hasSize(1)
    }

    @Test
    @DisplayName("필터를 통과한 첫 항목의 값을 쓴다. 통과한 항목이 없으면 켜지지 않는다")
    fun usesFirstPassedItem() {
        fetcher.page(url, price("정가 2,500,000원") + price("할인가 2,249,000원"))
        val crawl = register()
        crawlService.addFilter(chatId, crawl.id, FilterOp.CONTAINS, "할인가")

        assertThat(valueService.changeTrackValue(chatId, crawl.id, true).value!!.value).isEqualByComparingTo("2249000")

        crawlService.addFilter(chatId, crawl.id, FilterOp.CONTAINS, "없는말")
        valueService.changeTrackValue(chatId, crawl.id, false)
        assertThatThrownBy { valueService.changeTrackValue(chatId, crawl.id, true) }
            .isInstanceOf(BotException::class.java).hasMessageContaining("필터를 통과한 항목이 없어서")
        assertThat(crawlService.get(chatId, crawl.id).trackValue).isFalse()
    }

    @Test
    @DisplayName("끄면 더 쌓지 않고 쌓인 값은 남긴다. 크롤을 지우면 값도 지운다")
    fun offAndDelete() {
        fetcher.page(url, price("2,249,000원"))
        val crawl = register()
        valueService.changeTrackValue(chatId, crawl.id, true)

        valueService.changeTrackValue(chatId, crawl.id, false)
        runner.run(crawl.id)
        assertThat(values(crawl.id)).hasSize(1)

        crawlService.delete(chatId, crawl.id)
        assertThat(valueRepository.count()).isZero()
    }

    @Test
    @DisplayName("기간을 주면 그 이후 값만 시간 순서로 준다")
    fun since() {
        fetcher.page(url, price("2,249,000원"))
        val crawl = register()
        val now = ZonedDateTime.now()
        valueRepository.save(CrawlValue(crawl.id, now.minusDays(40), BigDecimal("2400000"), "2,400,000원"))
        valueRepository.save(CrawlValue(crawl.id, now.minusDays(3), BigDecimal("2300000"), "2,300,000원"))
        valueRepository.save(CrawlValue(crawl.id, now.minusDays(1), BigDecimal("2200000"), "2,200,000원"))

        assertThat(valueService.values(chatId, crawl.id, now.minusDays(7)).map { it.value })
            .containsExactly(BigDecimal("2300000.00"), BigDecimal("2200000.00"))
        assertThat(values(crawl.id)).hasSize(3)
        assertThatThrownBy { valueService.values(999L, crawl.id) }.isInstanceOf(BotException::class.java)
    }
}
