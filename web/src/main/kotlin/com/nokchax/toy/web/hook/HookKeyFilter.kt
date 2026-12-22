package com.nokchax.toy.web.hook

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.filter.OncePerRequestFilter

/** 빈으로 등록하지 않는다 (빈이면 서블릿 필터로도 등록돼 모든 요청에 걸린다) */
class HookKeyFilter(
    private val properties: HookProperties,
    private val rateLimiter: HookRateLimiter,
) : OncePerRequestFilter() {

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        if (!rateLimiter.tryAcquire(request.remoteAddr)) return response.error(HttpStatus.TOO_MANY_REQUESTS, "too many requests")
        if (!hasValidKey(request)) return response.error(HttpStatus.UNAUTHORIZED, "unauthorized")
        chain.doFilter(request, response)
    }

    private fun hasValidKey(request: HttpServletRequest): Boolean {
        val authorization = request.getHeader(HttpHeaders.AUTHORIZATION) ?: return false
        return properties.accepts(authorization.removePrefix("Bearer ").trim())
    }

    private fun HttpServletResponse.error(status: HttpStatus, message: String) {
        this.status = status.value()
        contentType = MediaType.APPLICATION_JSON_VALUE
        writer.write("""{"error":"$message"}""")
    }
}
