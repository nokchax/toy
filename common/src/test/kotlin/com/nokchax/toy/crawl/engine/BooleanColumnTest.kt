package com.nokchax.toy.crawl.engine

import com.nokchax.toy.common.domain.crawl.CrawlRepository
import com.nokchax.toy.common.domain.crawl.PageRepository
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
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate

@SpringBootTest
@Import(FakeFetcherConfig::class)
class BooleanColumnTest(
    @Autowired private val crawlService: CrawlService,
    @Autowired private val registrationService: CrawlRegistrationService,
    @Autowired private val fetcher: FakeFetcher,
    @Autowired private val pageRepository: PageRepository,
    @Autowired private val crawlRepository: CrawlRepository,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val url = "https://shop.example.com/bool"
    private val chatId = 300L

    @BeforeEach
    fun clean() {
        crawlRepository.deleteAll()
        pageRepository.deleteAll()
    }

    private fun stored(id: Long, column: String) = jdbc.queryForObject("select $column from crawls where id = ?", String::class.java, id)

    @Test
    @DisplayName("active 는 TRUE / FALSE 문자열로 저장된다")
    fun activeIsText() {
        fetcher.page(url, "<a href=\"/1\">a</a>")
        val crawl = registrationService.register(RegisterCrawl(chatId, "bool", url, "a")).crawl

        assertThat(stored(crawl.id, "active")).isEqualTo("TRUE")

        crawlService.setActive(chatId, crawl.id, false)
        assertThat(stored(crawl.id, "active")).isEqualTo("FALSE")
    }

    @Test
    @DisplayName("TRUE / FALSE 가 아닌 값은 DB 가 거부한다")
    fun checkConstraint() {
        fetcher.page(url, "<a href=\"/1\">a</a>")
        val crawl = registrationService.register(RegisterCrawl(chatId, "bool", url, "a")).crawl

        assertThatThrownBy { jdbc.update("update crawls set active = '1' where id = ?", crawl.id) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
    }
}
