package com.nokchax.toy.external.hook

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.web.filter.OncePerRequestFilter
import java.security.MessageDigest
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap

@ConfigurationProperties("toy.hook")
data class HookProperties(
    /** 폰(MacroDroid)이 보내는 키. 비어 있으면 /hook 요청을 모두 거부한다. internal API 키와 다른 값으로 둔다 */
    val apiKey: String = "",
    /** 접속 IP 하나가 1분에 보낼 수 있는 요청 수 (키를 맞히려는 시도도 여기 걸린다) */
    val maxRequestsPerMinute: Int = 30,
)

/**
 * /hook 아래 경로 전용 필터: 요청 수 제한 → 키 검사.
 * 빈으로 등록하지 않는다 (빈이면 서블릿 필터로도 등록돼 모든 요청에 걸린다). SecurityConfig 의 hook 체인에만 넣는다.
 */
class HookKeyFilter(
    private val properties: HookProperties,
    private val rateLimiter: HookRateLimiter,
) : OncePerRequestFilter() {

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        // forward-headers-strategy: native 라 리버스 프록시 뒤에서도 접속자 IP 다
        if (!rateLimiter.tryAcquire(request.remoteAddr)) return response.error(429, "too many requests")

        val expected = properties.apiKey
        val actual = request.getHeader("Authorization")?.removePrefix("Bearer ")?.trim()
        if (expected.isBlank() || actual == null || !MessageDigest.isEqual(expected.toByteArray(), actual.toByteArray())) {
            return response.error(401, "unauthorized")
        }
        chain.doFilter(request, response)
    }

    private fun HttpServletResponse.error(status: Int, message: String) {
        this.status = status
        contentType = "application/json"
        writer.write("""{"error":"$message"}""")
    }
}

/** IP 별 1분 단위 요청 수 제한 (메모리. external 이 하나만 뜨므로 충분하다) */
class HookRateLimiter(
    private val limitPerMinute: Int,
    private val clock: Clock,
) {
    private class Window(val minute: Long, var count: Int)

    private val windows = ConcurrentHashMap<String, Window>()

    fun tryAcquire(ip: String): Boolean {
        val minute = clock.millis() / 60_000
        if (windows.size > MAX_IPS) windows.values.removeIf { it.minute < minute }

        val window = windows.compute(ip) { _, old -> if (old == null || old.minute != minute) Window(minute, 1) else old.apply { count++ } }!!
        return window.count <= limitPerMinute
    }

    companion object {
        private const val MAX_IPS = 1000
    }
}
