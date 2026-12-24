package com.nokchax.toy.crawl.service

import com.nokchax.toy.common.domain.crawl.Crawl
import com.nokchax.toy.common.domain.crawl.CrawlRepository
import com.nokchax.toy.common.domain.crawl.Page
import com.nokchax.toy.common.domain.crawl.PageRepository
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.crawl.CrawlCleaner
import com.nokchax.toy.crawl.FakeFetcher
import com.nokchax.toy.crawl.FakeFetcherConfig
import com.nokchax.toy.crawl.config.CrawlProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import

@SpringBootTest
@Import(FakeFetcherConfig::class)
class CrawlRegistrationTest(
    @Autowired private val registrationService: CrawlRegistrationService,
    @Autowired private val properties: CrawlProperties,
    @Autowired private val fetcher: FakeFetcher,
    @Autowired private val pageRepository: PageRepository,
    @Autowired private val crawlRepository: CrawlRepository,
    @Autowired private val crawlCleaner: CrawlCleaner,
) {
    private val url = "https://shop.example.com/register"
    private val command = RegisterCrawl(300, "핫딜", url, "li")

    @BeforeEach
    fun clean() {
        crawlCleaner.clear()
        fetcher.page(url, "<ul>" + (1..20).joinToString("") { "<li>항목 $it</li>" } + "</ul>")
    }

    @Test
    fun `이름과 주소의 앞뒤 공백을 빼고 등록하고, 같은 주소의 페이지는 함께 쓴다`() {
        val first = registrationService.register(command.copy(name = " 핫딜 ", url = " $url "))
        registrationService.register(command.copy(name = "둘째"))

        assertThat(first.crawl.name).isEqualTo("핫딜")
        assertThat(first.crawl.url).isEqualTo(url)
        assertThat(first.crawl.cron).isEqualTo("0 */10 * * * *")
        assertThat(first.preview.total).isEqualTo(20)
        assertThat(first.preview.items).hasSize(properties.previewSize)
        assertThat(pageRepository.count()).isEqualTo(1)
    }

    @Test
    fun `등록할 수 없는 값은 이유를 말하고 저장하지 않는다`() {
        assertRejected(command.copy(name = " "), "이름이 비어있다옹")
        assertRejected(command.copy(name = "가".repeat(65)), "이름은 64자까지다옹")
        assertRejected(command.copy(selector = "a".repeat(513)), "selector 는 512자까지다옹")
        assertRejected(command.copy(selector = " "), "selector 가 비어있다옹")
        assertRejected(command.copy(selector = "table"), "selector 에 걸리는 항목이 없다옹: table")
        assertRejected(command.copy(url = "ftp://a.b"), "http(s) 주소만 된다옹: ftp://a.b")
        assertRejected(command.copy(url = "https://a.b/" + "a".repeat(2048)), "url 이 너무 길다옹")
        assertRejected(command.copy(cron = "0m"), "분 단위는 1~59m 로 적어줘라옹")

        assertThat(crawlRepository.count()).isZero()
    }

    @Test
    fun `채팅마다 정한 수까지만 등록한다`() {
        val page = pageRepository.save(Page(url))
        crawlRepository.saveAll((1..properties.maxCrawlsPerChat).map { Crawl(page, command.chatId, "크롤 $it", "li", cron = "0 */10 * * * *") })

        assertRejected(command, "크롤은 ${properties.maxCrawlsPerChat}개까지 등록할 수 있다옹")
        assertThat(registrationService.register(command.copy(chatId = 301)).crawl.name).isEqualTo("핫딜")
    }

    @Test
    fun `미리보기는 앞의 몇 개만 보여 주고 저장하지 않는다`() {
        val preview = registrationService.preview(url, "li")

        assertThat(preview.total).isEqualTo(20)
        assertThat(preview.items.map { it.text }).startsWith("항목 1", "항목 2").hasSize(properties.previewSize)
        assertThat(pageRepository.count()).isZero()
        assertThatThrownBy { registrationService.preview("example", "li") }.hasMessage("http(s) 주소만 된다옹: example")
    }

    @Test
    fun `주소의 앞뒤 공백은 미리보기 결과에 남지 않고, 길이에도 세지 않는다`() {
        val longest = "https://a.b/" + "a".repeat(2048 - "https://a.b/".length)
        fetcher.page(longest, "<li>항목</li>")

        assertThat(registrationService.preview("  $url ", "li").url).isEqualTo(url)
        assertThat(registrationService.preview("  $longest ", "li").url).isEqualTo(longest)
    }

    private fun assertRejected(command: RegisterCrawl, reason: String) {
        assertThatThrownBy { registrationService.register(command) }.isInstanceOf(BotException::class.java).hasMessage(reason)
    }
}
