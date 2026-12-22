package com.nokchax.toy.web.config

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
        if (notLoggedIn() && isLoopback(request.remoteAddr)) logInAsOwner()
        chain.doFilter(request, response)
    }

    private fun notLoggedIn(): Boolean {
        val current = SecurityContextHolder.getContext().authentication
        return current == null || current is AnonymousAuthenticationToken
    }

    private fun isLoopback(address: String?): Boolean {
        if (address == null) return false
        return runCatching { InetAddress.getByName(address).isLoopbackAddress }.getOrDefault(false)
    }

    private fun logInAsOwner() {
        val authorities = listOf(SimpleGrantedAuthority(NaverUserService.OWNER_ROLE))
        SecurityContextHolder.getContext().authentication = UsernamePasswordAuthenticationToken(OWNER, null, authorities)
    }

    companion object {
        const val OWNER = "verify-owner"
    }
}
