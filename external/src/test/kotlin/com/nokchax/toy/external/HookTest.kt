package com.nokchax.toy.external

import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.external.hook.HookRateLimiter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.ActiveProfiles
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** 폰이 결제 알림을 보내는 /hook/notifications: 키 · 원문 저장 · 중복 · 크기 제한 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class HookTest(
    @Autowired private val repository: LedgerRawMessageRepository,
) {
    @LocalServerPort
    private var port: Int = 0

    private val client = HttpClient.newHttpClient()

    private val sample = "[Web발신]\n신한카드(1234)승인 홍*동 12,500원(일시불)11/29 12:34 스타벅스강남점 누적1,234,567원"

    private fun post(body: String, key: String? = "hook-key", sourceApp: String? = "com.shcard.smartpay"): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI("http://localhost:$port/hook/notifications"))
            // MacroDroid 처럼 charset 없이 보낸다
            .header("Content-Type", "text/plain")
            .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray(Charsets.UTF_8)))
        key?.let { request.header("Authorization", "Bearer $it") }
        sourceApp?.let { request.header("X-Source-App", it) }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    @BeforeEach
    fun clean() {
        repository.deleteAll()
    }

    @Test
    fun `키가 없거나 틀리면 401 이고 저장하지 않는다`() {
        assertThat(post(sample, key = null).statusCode()).isEqualTo(401)
        assertThat(post(sample, key = "wrong").statusCode()).isEqualTo(401)
        assertThat(repository.count()).isZero()
    }

    @Test
    fun `알림 원문을 그대로 저장한다 (charset 이 없어도 UTF-8 한글)`() {
        val response = post(sample)

        assertThat(response.statusCode()).isEqualTo(200)
        assertThat(response.body()).contains("saved")
        val saved = repository.findAllByChatIdOrderByIdDesc(100L).single()
        assertThat(saved.body).isEqualTo(sample)
        assertThat(saved.sender).isEqualTo("com.shcard.smartpay")
        assertThat(saved.parseStatus).isEqualTo(LedgerParseStatus.PENDING)
    }

    @Test
    fun `같은 앱의 같은 알림은 한 번만 저장한다`() {
        post(sample)

        assertThat(post(sample).body()).contains("duplicate")
        assertThat(post(sample, sourceApp = "kakao").body()).contains("saved")
        assertThat(repository.count()).isEqualTo(2)
    }

    @Test
    fun `빈 본문은 저장하지 않고, 너무 긴 본문은 413`() {
        assertThat(post("   ").body()).contains("empty")
        assertThat(post("가".repeat(4001)).statusCode()).isEqualTo(413)
        assertThat(repository.count()).isZero()
    }

    @Test
    fun `hook 은 로그인 페이지로 보내지 않고, 다른 페이지는 여전히 로그인이 필요하다`() {
        val page = client.send(HttpRequest.newBuilder(URI("http://localhost:$port/")).GET().build(), HttpResponse.BodyHandlers.ofString())

        assertThat(post(sample).statusCode()).isEqualTo(200)
        assertThat(page.statusCode()).isEqualTo(302)
    }

    @Test
    fun `IP 하나당 1분에 정한 수까지만 받는다`() {
        var now = Instant.parse("2026-11-29T12:00:10Z")
        val clock = object : Clock() {
            override fun getZone() = ZoneOffset.UTC
            override fun withZone(zone: java.time.ZoneId?) = this
            override fun instant() = now
        }
        val limiter = HookRateLimiter(2, clock)

        assertThat((1..3).map { limiter.tryAcquire("1.2.3.4") }).containsExactly(true, true, false)
        assertThat(limiter.tryAcquire("5.6.7.8")).isTrue()

        now = now.plusSeconds(60)
        assertThat(limiter.tryAcquire("1.2.3.4")).isTrue()
    }
}
