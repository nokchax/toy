package com.nokchax.toy.web.hook

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class HookKeyFilterTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC)

    private fun filter(apiKey: String = "secret", limit: Int = 10) = HookKeyFilter(HookProperties(apiKey, limit), HookRateLimiter(limit, clock))

    private fun HookKeyFilter.call(authorization: String?): MockHttpServletResponse {
        val request = MockHttpServletRequest().apply { authorization?.let { addHeader("Authorization", it) } }
        val response = MockHttpServletResponse()
        val chain = MockFilterChain()
        doFilter(request, response, chain)
        assertThat(chain.request != null).isEqualTo(response.status == 200)
        return response
    }

    @Test
    fun `맞는 키는 Bearer 가 있든 없든 통과한다`() {
        assertThat(filter().call("Bearer secret ").status).isEqualTo(200)
        assertThat(filter().call("secret").status).isEqualTo(200)
    }

    @Test
    fun `키가 없거나 틀리거나, 정한 키가 비어 있으면 401 JSON 으로 거절한다`() {
        val denied = filter().call("Bearer wrong")
        assertThat(denied).extracting("status", "contentType", "contentAsString").containsExactly(401, "application/json", """{"error":"unauthorized"}""")

        assertThat(filter().call(null).status).isEqualTo(401)
        assertThat(filter(apiKey = "").call("Bearer ").status).isEqualTo(401)
        assertThat(filter(apiKey = " ").call(" ").status).isEqualTo(401)
    }

    @Test
    fun `너무 자주 부르면 키를 보기 전에 429 JSON 으로 거절한다`() {
        val filter = filter(limit = 1)
        filter.call("Bearer secret")

        assertThat(filter.call("Bearer secret")).extracting("status", "contentType", "contentAsString").containsExactly(429, "application/json", """{"error":"too many requests"}""")
    }
}
