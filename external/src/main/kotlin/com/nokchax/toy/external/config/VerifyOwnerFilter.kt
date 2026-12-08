package com.nokchax.toy.external.config

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.filter.OncePerRequestFilter
import java.net.InetAddress

/**
 * `verify` 프로필에서만 SecurityConfig 가 끼우는 필터: 로그인 없이 owner(ROLE_OWNER)로 들여보낸다.
 * 화면 데이터는 로그인한 사람이 아니라 toy.owner-chat-id 로 찾으므로 네이버 id 가 필요 없다.
 * 루프백에서 온 요청만 들여보낸다 (VerifyProfile 이 server.address=127.0.0.1 도 강제한다).
 */
class VerifyOwnerFilter : OncePerRequestFilter() {
    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val current = SecurityContextHolder.getContext().authentication
        if ((current == null || current is AnonymousAuthenticationToken) && isLoopback(request.remoteAddr)) {
            val owner = UsernamePasswordAuthenticationToken(OWNER, null, listOf(SimpleGrantedAuthority("ROLE_OWNER")))
            SecurityContextHolder.getContext().authentication = owner
        }
        chain.doFilter(request, response)
    }

    private fun isLoopback(address: String?): Boolean = address != null && runCatching { InetAddress.getByName(address).isLoopbackAddress }.getOrDefault(false)

    companion object {
        const val OWNER = "verify-owner"
    }
}
