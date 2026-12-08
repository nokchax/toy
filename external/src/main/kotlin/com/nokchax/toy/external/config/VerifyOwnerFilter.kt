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
