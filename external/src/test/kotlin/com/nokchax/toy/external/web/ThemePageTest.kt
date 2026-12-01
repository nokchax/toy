package com.nokchax.toy.external.web

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.core.io.ClassPathResource
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders

/** 테마 화면: 테마마다 미리보기 카드, 모든 화면이 그리기 전에 고른 테마를 넣는다 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ThemePageTest(
    @Autowired private val mockMvc: MockMvc,
) {
    private fun get(path: String) = mockMvc.perform(MockMvcRequestBuilders.get(path).with(oauth2Login().attributes { it["id"] = "owner-naver-id" }))
        .andReturn().response.getContentAsString(Charsets.UTF_8)

    @Test
    fun `테마마다 미리보기 카드가 있고, 메뉴에서 테마 화면으로 간다`() {
        val body = get("/theme")

        ThemePageController.THEMES.forEach { assertThat(body).contains("data-theme=\"${it.key}\"", it.name) }
        assertThat(body).contains("data-fixed=\"dark\"", "카푸치노 (Catppuccin)", "도쿄 나이트 (Tokyo Night)").doesNotContain("sunset", "ocean", "cherry")
        assertThat(body).contains("name=\"mode\" value=\"dark\"", "/theme.js")
        assertThat(get("/ledger")).contains("href=\"/theme\"", "localStorage.getItem('toy.theme')")
    }

    @Test
    fun `테마마다 style css 에 팔레트가 있다 (기본은 밝을 때 · 어두울 때, 고정 테마는 버전 바탕 + 메인색)`() {
        val css = ClassPathResource("static/style.css").inputStream.use { String(it.readAllBytes()) }
        fun block(selector: String) = Regex("""${Regex.escape(selector)} \{([^}]*)}""").find(css)?.groupValues?.get(1)

        ThemePageController.THEMES.forEach { theme ->
            val own = block("""[data-theme="${theme.key}"]""")
            if (theme.fixed == null) {
                assertThat(own).describedAs(theme.key).isNotNull().contains("--l-accent:", "--d-accent:", "--l-accent-bg:", "--d-accent-bg:")
            } else {
                assertThat(own).describedAs(theme.key).isNotNull().contains("--f-accent:", "--f-accent-5:", "--f-accent-bg:")
                val flavor = block("""[data-theme^="${theme.key.substringBeforeLast('-')}-"]""")
                assertThat(flavor).describedAs("${theme.key} 바탕").isNotNull().contains("--f-bg:", "--f-fg:", "--f-line:")
                assertThat((own + flavor).contains("--f-on-accent:")).describedAs("${theme.key} 강조색 위 글자").isTrue()
                // latte 만 밝은 테마 (head 스크립트의 규칙과 같아야 한다)
                assertThat(theme.fixed).isEqualTo(if (theme.key.startsWith("ctp-latte-")) "light" else "dark")
            }
        }
    }
}
