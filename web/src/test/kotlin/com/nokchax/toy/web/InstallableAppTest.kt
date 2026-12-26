package com.nokchax.toy.web

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/** 홈 화면에 추가해 앱처럼 열기 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class InstallableAppTest(
    @Autowired private val mockMvc: MockMvc,
) {

    @LocalServerPort
    private var port: Int = 0

    private fun get(path: String) = getWithoutLogin(port, path)

    @Test
    fun `설치에 필요한 파일은 로그인 없이 알맞은 형식으로 열린다`() {
        mapOf(
            "/manifest.json" to "application/json",
            "/sw.js" to "text/javascript",
            "/pwa.js" to "text/javascript",
            "/icons/icon.svg" to "image/svg+xml",
            "/icons/apple-touch-icon.png" to "image/png",
        ).forEach { (path, type) ->
            val response = get(path)
            assertThat(response.statusCode()).describedAs(path).isEqualTo(200)
            assertThat(response.headers().firstValue("Content-Type").orElse("")).describedAs(path).startsWith(type)
        }
    }

    @Test
    fun `manifest 는 브라우저 줄 없는 화면과 로그인 없이 열리는 아이콘을 알린다`() {
        val manifest = manifest()

        assertThat(manifest["display"].asString()).isEqualTo("standalone")
        assertThat(manifest["start_url"].asString()).isEqualTo("/")
        assertThat(manifest["icons"].toList().map { "${it["sizes"].asString()} ${it["purpose"].asString()}" })
            .containsExactlyInAnyOrder("192x192 any", "512x512 any", "192x192 maskable", "512x512 maskable")
        manifest["icons"].forEach { icon ->
            assertThat(get(icon["src"].asString()).statusCode()).describedAs(icon["src"].asString()).isEqualTo(200)
        }
    }

    @Test
    fun `앱을 여는 첫 화면 색은 기본 테마의 어두운 바탕색이다`() {
        val darkBackground = Regex("""--d-bg: (#[0-9a-f]{6})""").find(get("/style.css").body())!!.groupValues[1]
        val manifest = manifest()

        assertThat(manifest["background_color"].asString()).isEqualTo(darkBackground)
        assertThat(manifest["theme_color"].asString()).isEqualTo(darkBackground)
        assertThat(get("/login").body()).contains("""<meta name="theme-color" content="$darkBackground">""")
    }

    @Test
    fun `로그인 화면과 로그인한 화면 모두 앱으로 추가할 수 있다`() {
        val pages = listOf("/ledger", "/calendar", "/habits", "/todos", "/crawls", "/theme").associateWith { mockMvc.getAsOwner(it).body() }

        (pages + ("/login" to get("/login").body())).forEach { (path, body) ->
            assertThat(body).describedAs(path).contains("""rel="manifest" href="/manifest.json"""", """rel="apple-touch-icon"""", "/pwa.js", "viewport-fit=cover")
        }
    }

    private fun manifest(): JsonNode = JsonMapper().readTree(get("/manifest.json").body())
}
