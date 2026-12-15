package com.nokchax.toy.web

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
import com.nokchax.toy.common.domain.notification.NotificationRepository
import com.nokchax.toy.common.domain.notification.NotificationStatus
import com.nokchax.toy.common.domain.notification.NotificationsEnqueued
import com.nokchax.toy.web.config.LoginSuccessHandler
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import java.math.BigDecimal
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.ZoneId
import java.time.ZonedDateTime

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@RecordApplicationEvents
class WebApplicationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val pageRepository: PageRepository,
    @Autowired private val crawlRepository: CrawlRepository,
    @Autowired private val valueRepository: CrawlValueRepository,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val notificationRepository: NotificationRepository,
    @Autowired private val loginSuccessHandler: LoginSuccessHandler,
) {

    @LocalServerPort
    private var port: Int = 0

    private val client = HttpClient.newHttpClient()

    private fun get(path: String) = client.send(
        HttpRequest.newBuilder(URI("http://localhost:$port$path")).GET().build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    private fun owner(path: String): MockHttpServletResponse = mockMvc.perform(
        MockMvcRequestBuilders.get(path).with(oauth2Login().attributes { it["id"] = "owner-naver-id" }),
    ).andReturn().response

    private fun MockHttpServletResponse.body() = getContentAsString(Charsets.UTF_8)

    @Test
    fun `로그인하면 오너에게 시각 · IP · 브라우저를 알리고 첫 화면으로 보낸다`(events: ApplicationEvents) {
        notificationRepository.deleteAll()
        val request = MockHttpServletRequest().apply {
            remoteAddr = "203.0.113.7"
            addHeader("User-Agent", "Mozilla/5.0 (iPhone) Safari/604.1")
        }
        val response = MockHttpServletResponse()

        loginSuccessHandler.onAuthenticationSuccess(request, response, TestingAuthenticationToken("owner-naver-id", null, "ROLE_OWNER"))

        assertThat(response.redirectedUrl).isEqualTo("/")
        assertThat(request.getSession(false)!!.maxInactiveInterval).isEqualTo(30 * 24 * 60 * 60)
        val sent = notificationRepository.findAll().single()
        assertThat(sent.chatId).isEqualTo(100L)
        assertThat(sent.status).isEqualTo(NotificationStatus.PENDING)
        assertThat(events.stream(NotificationsEnqueued::class.java)).hasSize(1)
        assertThat(sent.body).contains("web 에 로그인했다옹", "IP: 203.0.113.7", "브라우저: Mozilla/5.0 (iPhone) Safari/604.1")
        assertThat(sent.body).containsPattern("""시각: \d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}""")
        notificationRepository.deleteAll()
    }

    @Test
    fun `이미 로그인한 세션으로 화면을 열 때는 알리지 않는다`() {
        notificationRepository.deleteAll()

        assertThat(owner("/crawls").status).isEqualTo(200)

        assertThat(notificationRepository.count()).isZero()
    }

    @Test
    fun `health 는 로그인 없이 열린다`() {
        assertThat(get("/health").statusCode()).isEqualTo(200)
    }

    @Test
    fun `로그인하지 않으면 로그인 페이지로 보내고, 로그인 페이지에는 네이버 로그인 버튼만 있다`() {
        val response = get("/")
        assertThat(response.statusCode()).isEqualTo(302)
        assertThat(response.headers().firstValue("Location").orElse("")).endsWith("/login")
        assertThat(response.headers().firstValue("Set-Cookie").orElse("")).describedAs("브라우저를 닫아도 30일 남는 세션 쿠키").contains("Max-Age=2592000")

        val login = get("/login").body()
        assertThat(login).contains("Sandbox", "네이버로 로그인", "/oauth2/authorization/naver")
        assertThat(login).doesNotContain("password")
    }

    @Test
    fun `verify 프로필이 없으면(운영) 모든 화면이 로그인을 거친다`() {
        listOf("/ledger", "/calendar", "/habits", "/crawls", "/theme").forEach { path ->
            val response = get(path)
            assertThat(response.statusCode()).describedAs(path).isEqualTo(302)
            assertThat(response.headers().firstValue("Location").orElse("")).describedAs(path).endsWith("/login")
        }
    }

    @Test
    fun `네이버 로그인 버튼은 네이버 인증 페이지로 보낸다`() {
        val response = get("/oauth2/authorization/naver")

        assertThat(response.statusCode()).isEqualTo(302)
        val location = response.headers().firstValue("Location").orElse("")
        assertThat(location).startsWith("https://nid.naver.com/oauth2.0/authorize").contains("client_id=test-client", "response_type=code")
    }

    @Test
    fun `로그인하면 가계부가 첫 화면이고, 메뉴는 가계부 · 캘린더 · 크롤 순서다`() {
        assertThat(owner("/").redirectedUrl).isEqualTo("/ledger")

        val page = owner("/crawls")

        assertThat(page.status).isEqualTo(200)
        assertThat(page.body()).contains("등록된 크롤이 없습니다", "/swipe.js")
        assertThat(Regex("""<nav aria-label="메뉴">(.*?)</nav>""", RegexOption.DOT_MATCHES_ALL).find(page.body())!!.groupValues[1])
            .containsSubsequence("가계부", "캘린더", "크롤")
    }

    @Test
    fun `캘린더 화면은 설정이 없어도 달력을 보여 주고 이유를 알린다`() {
        assertThat(get("/calendar").statusCode()).isEqualTo(302)

        val page = owner("/calendar?month=2026-12")

        assertThat(page.status).isEqualTo(200)
        assertThat(page.body()).contains("2026년 12월", "구글 캘린더 설정이 없다옹", "/calendar?month=2026-11", "/calendar?month=2027-01")
        assertThat(page.body()).doesNotContain("이 달 일정이 없어요")
        assertThat(Regex("""class="cal-day""").findAll(page.body()).count()).isEqualTo(35)
    }

    @Test
    fun `크롤 상세에서 값 추이 그래프를 본다`() {
        val page = pageRepository.save(Page("https://shop.example.com/gpu"))
        val crawl = crawlRepository.save(Crawl(page, 100L, "gpu", "div.price", cron = "0 0 10 * * *"))
        val now = ZonedDateTime.now()
        valueRepository.save(CrawlValue(crawl.id, now.minusDays(3), BigDecimal("2249000"), "2,249,000원"))
        valueRepository.save(CrawlValue(crawl.id, now.minusDays(2), null, "품절"))
        valueRepository.save(CrawlValue(crawl.id, now.minusDays(1), BigDecimal("2190000"), "2,190,000원"))

        val response = owner("/crawls/${crawl.id}?range=7d")

        assertThat(response.status).isEqualTo(200)
        val body = response.body()
        assertThat(body).contains("<svg class=\"chart\"", "<div class=\"hero\">2,190,000</div>", "최저 <span>2,190,000</span>", "최고 <span>2,249,000</span>", "품절")
        assertThat(Regex("""<path class="line"""").findAll(body).count()).isEqualTo(2)

        valueRepository.deleteAll()
        crawlRepository.delete(crawl)
        pageRepository.delete(page)
    }

    @Test
    fun `가계부 화면에서 이번 달 합계 · 월별 막대 · 분류별 · 결제 목록을 본다`() {
        assertThat(get("/ledger").statusCode()).isEqualTo(302)

        transactionRepository.deleteAll()
        merchantRepository.deleteAll()
        val merchant = merchantRepository.save(LedgerMerchant(100L, "쿠팡이츠", "쿠팡이츠"))
        val seoul = ZoneId.of("Asia/Seoul")
        val now = ZonedDateTime.now()
        val paidAt = ZonedDateTime.now(seoul).toLocalDate().atStartOfDay(seoul)
        val paid = LedgerTransaction(100L, null, merchant.id, LedgerTransactionSource.MANUAL, paidAt, BigDecimal("21000"), "KRW", "하나카드(0*3*)", 0)
        paid.categorize(Category("식비", "배달"))
        transactionRepository.save(paid)
        val canceled = LedgerTransaction(100L, null, merchant.id, LedgerTransactionSource.MANUAL, now, BigDecimal("5000"), "KRW", null, 0)
        canceled.cancel(now)
        transactionRepository.save(canceled)

        val response = owner("/ledger")

        assertThat(response.status).isEqualTo(200)
        val body = response.body()
        assertThat(body).contains("<div class=\"hero\" id=\"stat-total\">21,000원</div>", "쿠팡이츠", "<span class=\"tag\">배달</span>", "<span class=\"amount\">21,000원</span>", "<span class=\"pct\">100%</span>", "item canceled")
        assertThat(Regex("""class="bar-row""").findAll(body).count()).isEqualTo(6)
        assertThat(body).contains(
            "/ledger.js",
            "&quot;key&quot;:&quot;식비&gt;배달&quot;,&quot;major&quot;:&quot;식비&quot;,&quot;minor&quot;:&quot;배달&quot;,&quot;amount&quot;:21000,&quot;count&quot;:1",
            "data-stats-key=\"식비&gt;배달\"",
        )
        val today = paidAt.toLocalDate()
        assertThat(body).contains(
            "<span class=\"time\">00:00</span>",
            "id=\"ledger-cal\"",
            "href=\"#d-$today\" data-date=\"$today\"",
            "<span class=\"spent\">21,000</span>",
            "<section class=\"ledger-day\" id=\"d-$today\" data-date=\"$today\">",
            "data-krw=\"21000\"",
        )
        assertThat(owner("/ledger?month=2999-01").body()).contains("<div class=\"hero\" id=\"stat-total\">21,000원</div>")

        transactionRepository.deleteAll()
        merchantRepository.deleteAll()
    }
}
