package com.nokchax.toy.web.hook

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class HookRateLimiterTest {
    @Test
    fun `IP 하나당 1분에 정한 수까지만 받는다`() {
        var now = Instant.parse("2026-11-29T12:00:10Z")
        val clock = object : Clock() {
            override fun getZone() = ZoneOffset.UTC
            override fun withZone(zone: ZoneId?) = this
            override fun instant() = now
        }
        val limiter = HookRateLimiter(2, clock)

        assertThat((1..3).map { limiter.tryAcquire("1.2.3.4") }).containsExactly(true, true, false)
        assertThat(limiter.tryAcquire("5.6.7.8")).isTrue()

        now = now.plusSeconds(60)
        assertThat(limiter.tryAcquire("1.2.3.4")).isTrue()
    }
}
