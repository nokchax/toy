package com.nokchax.toy.external

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.ActiveProfiles
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

/** verify 프로필(에이전트 검증용 로컬 인스턴스): 루프백에서 로그인 없이 owner 로 화면을 연다 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = ["server.address=127.0.0.1"])
@ActiveProfiles("test", "verify")
class VerifyProfileTest {

    @LocalServerPort
    private var port: Int = 0

    private val client = HttpClient.newHttpClient()

    private fun get(path: String) = client.send(
        HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path")).GET().build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    @Test
    fun `로그인 없이 가계부 · 캘린더 · 습관 · 크롤 화면이 열린다`() {
        listOf("/ledger" to "가계부", "/calendar" to "캘린더", "/habits" to "습관", "/crawls" to "크롤").forEach { (path, title) ->
            val response = get(path)
            assertThat(response.statusCode()).describedAs(path).isEqualTo(200)
            assertThat(response.body()).describedAs(path).contains(title)
        }
    }

    @Test
    fun `결제 알림 키 검사는 그대로다`() {
        val response = client.send(
            HttpRequest.newBuilder(URI("http://127.0.0.1:$port/hook/notifications")).POST(HttpRequest.BodyPublishers.ofString("x")).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertThat(response.statusCode()).isEqualTo(401)
    }
}
