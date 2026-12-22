package com.nokchax.toy.api.config

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import java.security.MessageDigest

@Component
class ApiKeyFilter(
    private val properties: ApiProperties,
) : OncePerRequestFilter() {

    override fun shouldNotFilter(request: HttpServletRequest): Boolean = request.requestURI == "/health"

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        if (!authorized(request)) return reject(response)
        chain.doFilter(request, response)
    }

    private fun authorized(request: HttpServletRequest): Boolean {
        val expected = properties.apiKey.ifBlank { return false }
        val actual = sentKey(request) ?: return false
        return MessageDigest.isEqual(expected.toByteArray(), actual.toByteArray())
    }

    private fun sentKey(request: HttpServletRequest): String? = request.getHeader("X-Api-Key")
        ?: request.getHeader("Authorization")?.removePrefix("Bearer ")?.trim()

    private fun reject(response: HttpServletResponse) {
        response.status = HttpStatus.UNAUTHORIZED.value()
        response.contentType = "application/json"
        response.writer.write("""{"error":"unauthorized"}""")
    }
}
