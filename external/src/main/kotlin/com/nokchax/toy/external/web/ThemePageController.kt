package com.nokchax.toy.external.web

import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping

/**
 * 테마 고르기: 테마마다 미리보기 카드를 보여 주고, 누르면 바로 바꾼다.
 * 고른 것은 이 브라우저의 localStorage 에 둔다 (서버에 저장하지 않는다). 색은 style.css 의 [data-theme] 팔레트.
 * 기본 테마는 밝게 · 어둡게 짝이라 밝기 설정을 따르고, 카푸치노 · 도쿄 나이트는 버전마다 밝기가 정해져 있다 (fixed).
 */
@Controller
class ThemePageController {
    @GetMapping("/theme")
    fun theme(model: Model): String {
        model.addAttribute("groups", GROUPS)
        return "theme"
    }

    companion object {
        val GROUPS = listOf(
            ThemeGroup(
                "기본",
                "밝기 설정(기기 설정 · 밝게 · 어둡게)을 따라요",
                listOf(
                    Theme("indigo", "인디고", "차분한 남보라 (처음 테마)"),
                    Theme("forest", "숲", "초록, 살짝 푸른 바탕"),
                    Theme("mono", "모노", "흑백, 색 없이 진하기만"),
                ),
            ),
            ThemeGroup(
                "카푸치노 (Catppuccin)",
                "파스텔. 버전마다 밝기가 정해져 있어요 (Latte 만 밝음)",
                listOf(
                    Theme("ctp-macchiato-mauve", "보라 · Macchiato", "어두움", fixed = "dark"),
                    Theme("ctp-mocha-mauve", "보라 · Mocha", "가장 어두움", fixed = "dark"),
                    Theme("ctp-latte-green", "초록 · Latte", "밝음", fixed = "light"),
                    Theme("ctp-frappe-green", "초록 · Frappé", "덜 어두움", fixed = "dark"),
                    Theme("ctp-macchiato-green", "초록 · Macchiato", "어두움", fixed = "dark"),
                    Theme("ctp-mocha-green", "초록 · Mocha", "가장 어두움", fixed = "dark"),
                    Theme("ctp-latte-blue", "파랑 · Latte", "밝음", fixed = "light"),
                    Theme("ctp-frappe-blue", "파랑 · Frappé", "덜 어두움", fixed = "dark"),
                    Theme("ctp-macchiato-blue", "파랑 · Macchiato", "어두움", fixed = "dark"),
                    Theme("ctp-mocha-blue", "파랑 · Mocha", "가장 어두움", fixed = "dark"),
                ),
            ),
            ThemeGroup(
                "도쿄 나이트 (Tokyo Night)",
                "푸른 밤. 모두 어두운 테마예요",
                listOf(
                    Theme("tn-night-blue", "파랑 · Night", "가장 어두움", fixed = "dark"),
                    Theme("tn-storm-blue", "파랑 · Storm", "조금 밝은 남색", fixed = "dark"),
                    Theme("tn-moon-blue", "파랑 · Moon", "부드러운 색", fixed = "dark"),
                    Theme("tn-night-magenta", "보라 · Night", "가장 어두움", fixed = "dark"),
                    Theme("tn-storm-magenta", "보라 · Storm", "조금 밝은 남색", fixed = "dark"),
                    Theme("tn-moon-magenta", "보라 · Moon", "부드러운 색", fixed = "dark"),
                ),
            ),
        )

        val THEMES = GROUPS.flatMap { it.themes }
    }
}

data class ThemeGroup(val name: String, val description: String, val themes: List<Theme>)

/** fixed: 밝기가 정해진 테마면 "light" · "dark", 밝기 설정을 따르면 null */
data class Theme(val key: String, val name: String, val description: String, val fixed: String? = null)
