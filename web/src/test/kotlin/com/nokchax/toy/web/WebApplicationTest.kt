package com.nokchax.toy.web

import com.nokchax.toy.common.domain.notification.NotificationRepository
import com.nokchax.toy.common.domain.notification.NotificationStatus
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
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc

/** 로그인과 화면 보호 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class WebApplicationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val notificationRepository: NotificationRepository,
    @Autowired private val loginSuccessHandler: LoginSuccessHandler,
) {

    @LocalServerPort
    private var port: Int = 0

    private fun get(path: String) = getWithoutLogin(port, path)

    private fun owner(path: String) = mockMvc.getAsOwner(path)

    @Test
    fun `로그인하면 오너에게 시각 · IP · 브라우저를 알리고 첫 화면으로 보낸다`() {
        notificationRepository.deleteAll()
        val request = MockHttpServletRequest().apply {
            remoteAddr = "203.0.113.7"
            addHeader("User-Agent", "Mozilla/5.0 (iPhone) Safari/604.1")
        }
        val response = MockHttpServletResponse()

        loginSuccessHandler.onAuthenticationSuccess(request, response, TestingAuthenticationToken(OWNER_NAVER_ID, null, "ROLE_OWNER"))

        assertThat(response.redirectedUrl).isEqualTo("/")
        assertThat(request.getSession(false)!!.maxInactiveInterval).isEqualTo(30 * 24 * 60 * 60)
        val sent = notificationRepository.findAll().single()
        assertThat(sent.chatId).isEqualTo(100L)
        assertThat(sent.status).isEqualTo(NotificationStatus.PENDING)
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
        listOf("/ledger", "/calendar", "/habits", "/todos", "/crawls", "/theme").forEach { path ->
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
}
