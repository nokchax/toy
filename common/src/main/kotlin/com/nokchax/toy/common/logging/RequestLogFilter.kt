package com.nokchax.toy.common.logging

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.util.ContentCachingRequestWrapper
import org.springframework.web.util.ContentCachingResponseWrapper

/**
 * 웹 요청 로그 (internal · external). 요청마다 requestId 를 붙이고 두 줄을 남긴다.
 * - 받음: 메서드 · 경로 · 쿼리 · 헤더
 * - 끝남: 상태 · 걸린 시간 · 요청 본문 · 응답 본문 · 응답 헤더
 * 값은 JSON 필드(http.request.headers 등)로 넣어서 Kibana 에서 거른다. 콘솔에는 메시지만 보인다.
 * 키 · 쿠키 헤더와 로그인 쿼리 값은 가리고, 본문은 [MAX_LOG_BODY_BYTES] 까지만 남긴다.
 * 웹 앱이 가장 앞 필터로 등록한다 (키 검사에서 막힌 요청도 남긴다).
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
            val line = "${request.method} ${request.requestURI}"
            log.atInfo {
                message = "요청 받음 $line"
                payload = fields(
                    "http.request.method" to request.method,
                    "url.path" to request.requestURI,
                    "url.query" to maskQuery(request.queryString),
                    "http.request.headers" to headers(request.headerNames.toList()) { request.getHeaders(it).toList() },
                )
            }
            try {
                chain.doFilter(cachedRequest, cachedResponse ?: response)
            } finally {
                val current = cachedResponse ?: response
                try {
                    log.atInfo {
                        message = "$line → ${current.status} (${(System.nanoTime() - started) / 1_000_000}ms)"
                        payload = fields(
                            "http.response.status_code" to current.status,
                            "event.duration_ms" to (System.nanoTime() - started) / 1_000_000,
                            "http.request.body.content" to body(cachedRequest.contentAsByteArray, request.contentType, request.contentLengthLong),
                            "http.response.body.content" to cachedResponse?.let { body(it.contentAsByteArray, it.contentType) },
                            "http.response.headers" to headers(current.headerNames.distinct()) { current.getHeaders(it).toList() },
                        )
                    }
                } finally {
                    cachedResponse?.copyBodyToResponse()
                }
            }
        }
    }

    companion object {
        private val SECRET_HEADERS = setOf("authorization", "x-api-key", "cookie", "set-cookie", "proxy-authorization")
        private val SECRET_QUERY = setOf("code", "state", "token", "access_token", "key", "api_key", "password", "secret")
        private val TEXT_TYPES = listOf("json", "text/plain", "xml", "x-www-form-urlencoded", "javascript")
        private const val MASK = "***"

        /** 값이 null 인 필드는 뺀다 */
        private fun fields(vararg pairs: Pair<String, Any?>): Map<String, Any?> = pairs.filter { it.second != null }.toMap()

        internal fun headers(names: List<String>, values: (String) -> List<String>): Map<String, String> = names.associate { name ->
            name.lowercase() to if (name.lowercase() in SECRET_HEADERS) MASK else values(name).joinToString(", ")
        }

        internal fun maskQuery(query: String?): String? = query?.split("&")?.joinToString("&") { pair ->
            val key = pair.substringBefore("=")
            if (key.lowercase() in SECRET_QUERY && pair.contains("=")) "$key=$MASK" else pair
        }

        /** 글(JSON · 텍스트 · 폼)은 내용을 [MAX_LOG_BODY_BYTES] 까지, 그 밖(HTML · 사진 등)은 종류와 크기만 */
        internal fun body(bytes: ByteArray, contentType: String?, total: Long = bytes.size.toLong()): String? {
            if (bytes.isEmpty()) return null
            val type = contentType?.lowercase() ?: ""
            if (TEXT_TYPES.none { it in type } && type.isNotEmpty()) return "(${type.substringBefore(";")} ${maxOf(total, bytes.size.toLong())} bytes)"
            return clipForLog(bytes, total)
        }
    }
}
