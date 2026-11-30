package com.nokchax.toy.common.logging

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.filter.OncePerRequestFilter

/**
 * 웹 요청 한 줄 로그 (메서드 · 경로 · 상태 · 걸린 시간) + 요청마다 requestId.
 * 쿼리 · 본문 · 헤더는 남기지 않는다 (키 · 알림 원문이 들어 있다).
 * 웹 앱(internal · external)이 가장 앞 필터로 등록한다. 키 검사에서 막힌 요청도 남기기 위해서다.
 */
class RequestLogFilter(
    private val skip: (path: String) -> Boolean,
) : OncePerRequestFilter() {
    private val log = KotlinLogging.logger {}

    override fun shouldNotFilter(request: HttpServletRequest): Boolean = skip(request.requestURI)

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val started = System.nanoTime()
        withLogFields(LogFields.REQUEST_ID to shortId()) {
            try {
                chain.doFilter(request, response)
            } finally {
                log.info { "${request.method} ${request.requestURI} → ${response.status} (${(System.nanoTime() - started) / 1_000_000}ms)" }
            }
        }
    }
}
