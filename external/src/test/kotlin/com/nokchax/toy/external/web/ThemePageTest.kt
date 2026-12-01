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
        assertThat(body).contains("name=\"mode\" value=\"dark\"", "/theme.js")
        assertThat(get("/ledger")).contains("href=\"/theme\"", "localStorage.getItem('toy.theme')")
    }

    @Test
    fun `테마마다 style css 에 밝을 때 · 어두울 때 팔레트가 있다`() {
        val css = ClassPathResource("static/style.css").inputStream.use { String(it.readAllBytes()) }

        ThemePageController.THEMES.forEach { theme ->
            val block = Regex("""\[data-theme="${theme.key}"] \{([^}]*)}""").find(css)?.groupValues?.get(1)
            assertThat(block).describedAs(theme.key).isNotNull().contains("--l-accent:", "--d-accent:", "--l-accent-bg:", "--d-accent-bg:")
        }
    }
}
