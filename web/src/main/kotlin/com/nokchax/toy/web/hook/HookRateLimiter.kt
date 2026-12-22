package com.nokchax.toy.web.hook

import java.time.Clock
import java.util.concurrent.ConcurrentHashMap

class HookRateLimiter(
    private val limitPerMinute: Int,
    private val clock: Clock,
) {
    private class Window(val minute: Long, val count: Int)

    private val windows = ConcurrentHashMap<String, Window>()

    fun tryAcquire(ip: String): Boolean {
        val minute = clock.millis() / MILLIS_PER_MINUTE
        if (windows.size > MAX_IPS) windows.values.removeIf { it.minute < minute }

        val window = windows.merge(ip, Window(minute, 1)) { last, first -> if (last.minute == minute) Window(minute, last.count + 1) else first }!!
        return window.count <= limitPerMinute
    }

    companion object {
        private const val MAX_IPS = 1000
        private const val MILLIS_PER_MINUTE = 60_000
    }
}
