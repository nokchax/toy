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
    val apiKey: String = "",
    val maxRequestsPerMinute: Int = 30,
)

/** 빈으로 등록하지 않는다 (빈이면 서블릿 필터로도 등록돼 모든 요청에 걸린다) */
class HookKeyFilter(
    private val properties: HookProperties,
    private val rateLimiter: HookRateLimiter,
) : OncePerRequestFilter() {

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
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
