package com.nokchax.toy.common.logging

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.util.ContentCachingRequestWrapper
import org.springframework.web.util.ContentCachingResponseWrapper

/**
 * 웹 요청 로그 (internal · external). 요청마다 requestId 를 붙이고, 끝날 때 한 줄을 남긴다.
 * 메시지는 콘솔에서 읽기 쉬운 요약([summary], "POST /mcp → 200 (12ms)"), 값은 모두 JSON 필드(camelCase)로 넣는다:
 * requestMethod · requestUri · requestParam · requestIp · requestHeader · requestBody · responseStatus · responseHeader · responseBody · elapsedTime(ms).
 * 헤더는 필드 하나에 JSON 문자열로 넣는다 (헤더마다 OpenSearch 필드가 생기지 않게).
 * 키 · 쿠키 헤더와 로그인 쿼리 값은 가리고, 본문은 [MAX_LOG_BODY_BYTES] 까지만 남긴다.
 * 웹 앱이 가장 앞 필터로 등록한다 (키 검사에서 막힌 요청도 남긴다). 체인에서 예외가 나도 finally 에서 남긴다.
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
                val current = cachedResponse ?: response
                val elapsed = (System.nanoTime() - started) / 1_000_000
                try {
                    log.atInfo {
                        message = summary(request.method, request.requestURI, current.status, elapsed)
                        payload = fields(
                            "requestMethod" to request.method,
                            "requestUri" to request.requestURI,
                            "requestParam" to maskQuery(request.queryString),
                            "requestIp" to clientIp(request.getHeader("X-Forwarded-For"), request.remoteAddr),
                            "requestHeader" to jsonObject(headers(request.headerNames.toList()) { request.getHeaders(it).toList() }),
                            "requestBody" to body(cachedRequest.contentAsByteArray, request.contentType, request.contentLengthLong),
                            "responseStatus" to current.status,
                            "responseHeader" to jsonObject(headers(current.headerNames.distinct()) { current.getHeaders(it).toList() }),
                            "responseBody" to cachedResponse?.let { body(it.contentAsByteArray, it.contentType) },
                            "elapsedTime" to elapsed,
                        )
                    }
                } finally {
                    cachedResponse?.copyBodyToResponse()
                }
            }
        }
    }

    companion object {
        /** "POST /mcp → 200 (12ms)". 같은 값은 필드에도 있다 */
        internal fun summary(method: String, uri: String, status: Int, elapsedMs: Long) = "$method $uri → $status (${elapsedMs}ms)"

        private val SECRET_HEADERS = setOf("authorization", "x-api-key", "cookie", "set-cookie", "proxy-authorization")
        private val SECRET_QUERY = setOf("code", "state", "token", "access_token", "key", "api_key", "password", "secret")
        private val TEXT_TYPES = listOf("json", "text/plain", "xml", "x-www-form-urlencoded", "javascript")
        private const val MASK = "***"

        /** 값이 null 인 필드는 뺀다 */
        private fun fields(vararg pairs: Pair<String, Any?>): Map<String, Any?> = pairs.filter { it.second != null }.toMap()

        internal fun headers(names: List<String>, values: (String) -> List<String>): Map<String, String> = names.associate { name ->
            name.lowercase() to if (name.lowercase() in SECRET_HEADERS) MASK else values(name).joinToString(", ")
        }

        /** {"content-type":"application/json", …}. 비어 있으면 null */
        internal fun jsonObject(map: Map<String, String>): String? = map.takeIf { it.isNotEmpty() }
            ?.entries?.joinToString(",", "{", "}") { (key, value) -> "${jsonString(key)}:${jsonString(value)}" }

        private fun jsonString(text: String): String = buildString {
            append('"')
            text.forEach { c ->
                when {
                    c == '"' -> append("\\\"")
                    c == '\\' -> append("\\\\")
                    c == '\n' -> append("\\n")
                    c == '\r' -> append("\\r")
                    c == '\t' -> append("\\t")
                    c < ' ' -> append("\\u%04x".format(c.code))
                    else -> append(c)
                }
            }
            append('"')
        }

        /** 리버스 프록시(external) 뒤에서는 X-Forwarded-For 의 첫 주소가 실제 요청한 곳이다 */
        internal fun clientIp(forwardedFor: String?, remoteAddr: String?): String? = forwardedFor?.substringBefore(',')?.trim()?.ifEmpty { null } ?: remoteAddr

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
