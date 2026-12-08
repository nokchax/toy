package com.nokchax.toy.internal.config

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import java.security.MessageDigest

@Component
class ApiKeyFilter(
    private val properties: InternalProperties,
) : OncePerRequestFilter() {

    override fun shouldNotFilter(request: HttpServletRequest): Boolean = request.requestURI == "/health"

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val expected = properties.apiKey
        val actual = request.getHeader("X-Api-Key") ?: request.getHeader("Authorization")?.removePrefix("Bearer ")?.trim()

        if (expected.isBlank() || actual == null || !MessageDigest.isEqual(expected.toByteArray(), actual.toByteArray())) {
            response.status = HttpStatus.UNAUTHORIZED.value()
            response.contentType = "application/json"
            response.writer.write("""{"error":"unauthorized"}""")
            return
        }
        chain.doFilter(request, response)
    }
}
