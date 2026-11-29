package com.nokchax.toy.external

import com.nokchax.toy.common.domain.crawl.Crawl
import com.nokchax.toy.common.domain.crawl.CrawlRepository
import com.nokchax.toy.common.domain.crawl.CrawlValue
import com.nokchax.toy.common.domain.crawl.CrawlValueRepository
import com.nokchax.toy.common.domain.crawl.Page
import com.nokchax.toy.common.domain.crawl.PageRepository
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.ActiveProfiles
import java.math.BigDecimal
import java.net.CookieManager
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.ZonedDateTime

/** 실제 서버를 띄워 로그인 요구 → 폼 로그인 → 목록 페이지 흐름을 확인한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ExternalApplicationTest(
    @Autowired private val pageRepository: PageRepository,
    @Autowired private val crawlRepository: CrawlRepository,
    @Autowired private val valueRepository: CrawlValueRepository,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
) {

    @LocalServerPort
    private var port: Int = 0

    private fun client() = HttpClient.newBuilder().cookieHandler(CookieManager()).build()

    private fun get(client: HttpClient, path: String) = client.send(
        HttpRequest.newBuilder(URI("http://localhost:$port$path")).GET().build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    private fun login(client: HttpClient, password: String): HttpResponse<String> {
        val csrf = Regex("""name="_csrf"[^>]*value="([^"]+)"""").find(get(client, "/login").body())!!.groupValues[1]
        val form = mapOf("username" to "owner", "password" to password, "_csrf" to csrf)
            .entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, Charsets.UTF_8)}" }
        return client.send(
            HttpRequest.newBuilder(URI("http://localhost:$port/login"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
    }

    @Test
    fun `health 는 로그인 없이 열린다`() {
        assertThat(get(client(), "/health").statusCode()).isEqualTo(200)
    }

    @Test
    fun `로그인하지 않으면 로그인 페이지로 보낸다`() {
        val response = get(client(), "/")

        assertThat(response.statusCode()).isEqualTo(302)
        assertThat(response.headers().firstValue("Location").orElse("")).endsWith("/login")
    }

    @Test
    fun `비밀번호가 틀리면 로그인되지 않는다`() {
        val client = client()

        assertThat(login(client, "wrong").headers().firstValue("Location").orElse("")).contains("/login?error")
        assertThat(get(client, "/").statusCode()).isEqualTo(302)
    }

    @Test
    fun `로그인하면 크롤 목록 페이지를 본다`() {
        val client = client()
        login(client, "secret")

        val page = get(client, "/")

        assertThat(page.statusCode()).isEqualTo(200)
        assertThat(page.body()).contains("등록된 크롤이 없습니다")
    }

    @Test
    fun `크롤 상세에서 값 추이 그래프를 본다`() {
        val page = pageRepository.save(Page("https://shop.example.com/gpu"))
        val crawl = crawlRepository.save(Crawl(page, 100L, "gpu", "div.price", cron = "0 0 10 * * *"))
        val now = ZonedDateTime.now()
        valueRepository.save(CrawlValue(crawl.id, now.minusDays(3), BigDecimal("2249000"), "2,249,000원"))
        valueRepository.save(CrawlValue(crawl.id, now.minusDays(2), null, "품절"))
        valueRepository.save(CrawlValue(crawl.id, now.minusDays(1), BigDecimal("2190000"), "2,190,000원"))
        val client = client()
        login(client, "secret")

        val response = get(client, "/crawls/${crawl.id}?range=7d")

        assertThat(response.statusCode()).isEqualTo(200)
        val body = response.body()
        assertThat(body).contains("<svg class=\"chart\"", "현재 <strong>2,190,000</strong>", "최저 <span>2,190,000</span>", "최고 <span>2,249,000</span>", "품절")
        // 품절에서 선이 끊겨 두 조각으로 그린다
        assertThat(Regex("""<path class="line"""").findAll(body).count()).isEqualTo(2)

        valueRepository.deleteAll()
        crawlRepository.delete(crawl)
        pageRepository.delete(page)
    }

    @Test
    fun `가계부 화면에서 이번 달 합계 · 월별 막대 · 분류별 · 결제 목록을 본다`() {
        assertThat(get(client(), "/ledger").statusCode()).isEqualTo(302)

        // HookTest 가 남긴 결제
        transactionRepository.deleteAll()
        merchantRepository.deleteAll()
        val merchant = merchantRepository.save(LedgerMerchant(100L, "쿠팡이츠", "쿠팡이츠"))
        val now = ZonedDateTime.now()
        val paid = LedgerTransaction(100L, null, merchant.id, LedgerTransactionSource.MANUAL, now, BigDecimal("21000"), "KRW", "하나카드(0*3*)", 0)
        paid.categorize(Category("식비", "배달"))
        transactionRepository.save(paid)
        val canceled = LedgerTransaction(100L, null, merchant.id, LedgerTransactionSource.MANUAL, now, BigDecimal("5000"), "KRW", null, 0)
        canceled.cancel(now)
        transactionRepository.save(canceled)
        val client = client()
        login(client, "secret")

        val response = get(client, "/ledger")

        assertThat(response.statusCode()).isEqualTo(200)
        val body = response.body()
        assertThat(body).contains("합계 <strong>21,000원</strong>", "쿠팡이츠", "식비 &gt; 배달", "하나카드(0*3*)", "width: 100%", "2.1만", "class=\"canceled\"")
        assertThat(Regex("""<rect class="bar""").findAll(body).count()).isEqualTo(6)
        // 다음 달 · 잘못된 달은 이번 달로
        assertThat(get(client, "/ledger?month=2999-01").body()).contains("합계 <strong>21,000원</strong>")

        transactionRepository.deleteAll()
        merchantRepository.deleteAll()
    }
}
