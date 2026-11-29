package com.nokchax.toy.external.web

import jakarta.servlet.http.HttpServletRequest
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.WebAttributes
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam

/** 로그인 화면: 네이버 로그인 버튼만. 실패하면 이유(허용되지 않은 계정이면 그 id)를 보여 준다 */
@Controller
class LoginController {

    @GetMapping("/login")
    fun login(
        @RequestParam(required = false) error: String?,
        @RequestParam(required = false) logout: String?,
        request: HttpServletRequest,
        model: Model,
    ): String {
        val failure = request.getSession(false)?.getAttribute(WebAttributes.AUTHENTICATION_EXCEPTION) as? AuthenticationException
        model.addAttribute("error", error?.let { failure?.message ?: "로그인하지 못했다옹" })
        model.addAttribute("loggedOut", logout != null)
        return "login"
    }
}
