package com.nokchax.toy.external.web

import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping

/**
 * 테마 고르기: 테마마다 미리보기 카드를 보여 주고, 누르면 바로 바꾼다.
 * 고른 것은 이 브라우저의 localStorage 에 둔다 (서버에 저장하지 않는다). 색은 style.css 의 [data-theme] 팔레트.
 */
@Controller
class ThemePageController {
    @GetMapping("/theme")
    fun theme(model: Model): String {
        model.addAttribute("themes", THEMES)
        return "theme"
    }

    companion object {
        val THEMES = listOf(
            Theme("indigo", "인디고", "기본. 차분한 남보라"),
            Theme("forest", "숲", "초록, 살짝 푸른 바탕"),
            Theme("sunset", "노을", "주황, 따뜻한 종이 같은 바탕"),
            Theme("ocean", "바다", "청록, 시원한 바탕"),
            Theme("cherry", "체리", "분홍"),
            Theme("mono", "모노", "흑백, 색 없이 진하기만"),
        )
    }
}

data class Theme(val key: String, val name: String, val description: String)
