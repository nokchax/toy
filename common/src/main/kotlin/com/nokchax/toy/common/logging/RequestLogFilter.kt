package com.nokchax.toy.common.logging

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.util.ContentCachingRequestWrapper
import org.springframework.web.util.ContentCachingResponseWrapper

/**
 * 헤더는 필드 하나에 JSON 문자열로 넣는다 (헤더마다 OpenSearch 필드가 생기지 않게).
 */
class RequestLogFilter(
    private val skip: (path: String) -> Boolean,
    /** 응답을 흘려보내는 요청(SSE). 응답 본문을 잡으면 끝날 때까지 버퍼에 묶이므로 요청 본문만 남긴다 */
    private val streaming: (HttpServletRequest) -> Boolean = { false },
) : OncePerRequestFilter() {
    private val log = KotlinLogging.logger {}

    override fun shouldNotFilter(request: HttpServletRequest): Boolean = skip(request.requestURI)

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val started = System.nanoTime()
        withLogFields(LogFields.REQUEST_ID to shortId()) {
            val cachedRequest = ContentCachingRequestWrapper(request, MAX_LOG_BODY_BYTES)
            val cachedResponse = if (streaming(request)) null else ContentCachingResponseWrapper(response)
            try {
                chain.doFilter(cachedRequest, cachedResponse ?: response)
            } finally {
                try {
                    logExchange(cachedRequest, cachedResponse ?: response, elapsedMs(started))
                } finally {
                    cachedResponse?.copyBodyToResponse()
                }
            }
        }
    }

    private fun logExchange(request: ContentCachingRequestWrapper, response: HttpServletResponse, elapsed: Long) = log.atInfo {
        message = RequestLogFields.summary(request.method, request.requestURI, response.status, elapsed)
        payload = (requestFields(request) + responseFields(response) + ("elapsedTime" to elapsed)).filterValues { it != null }
    }

    private fun requestFields(request: ContentCachingRequestWrapper): Map<String, Any?> = mapOf(
        "requestMethod" to request.method,
        "requestUri" to request.requestURI,
        "requestParam" to RequestLogFields.maskQuery(request.queryString),
        "requestIp" to RequestLogFields.clientIp(request.getHeader("X-Forwarded-For"), request.remoteAddr),
        "requestHeader" to RequestLogFields.jsonObject(RequestLogFields.headers(request.headerNames.toList()) { request.getHeaders(it).toList() }),
        "requestBody" to RequestLogFields.body(request.contentAsByteArray, request.contentType, request.contentLengthLong),
    )

    private fun responseFields(response: HttpServletResponse): Map<String, Any?> = mapOf(
        "responseStatus" to response.status,
        "responseHeader" to RequestLogFields.jsonObject(RequestLogFields.headers(response.headerNames.distinct()) { response.getHeaders(it).toList() }),
        "responseBody" to (response as? ContentCachingResponseWrapper)?.let { RequestLogFields.body(it.contentAsByteArray, it.contentType) },
    )
}
