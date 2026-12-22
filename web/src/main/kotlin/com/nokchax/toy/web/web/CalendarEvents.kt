package com.nokchax.toy.web.web

import com.nokchax.toy.common.calendar.CalendarEventView
import com.nokchax.toy.common.calendar.CalendarService
import com.nokchax.toy.common.function.thisMonth
import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.annotation.PreDestroy
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.YearMonth
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

private val log = KotlinLogging.logger {}

@Component
class CalendarEvents(
    private val calendarService: CalendarService,
    private val clock: Clock,
) {
    private val executor = Executors.newVirtualThreadPerTaskExecutor()

    private val loading = ConcurrentHashMap<YearMonth, CompletableFuture<List<CalendarEventView>>>()

    private val loaded = ConcurrentHashMap<YearMonth, Loaded>()

    private data class Loaded(val at: Instant, val events: List<CalendarEventView>)

    fun of(month: YearMonth): List<CalendarEventView> {
        val last = loaded[month]
        if (last == null || age(last) >= WAIT_FOR_RELOAD_AFTER) return loadAndWait(month)
        if (age(last) >= RELOAD_IN_BACKGROUND_AFTER) load(month)
        return last.events
    }

    fun prefetch(month: YearMonth = clock.thisMonth()) {
        val last = loaded[month]
        if (last == null || age(last) >= RELOAD_IN_BACKGROUND_AFTER) load(month)
    }

    @PreDestroy
    fun close() = executor.close()

    private fun age(loaded: Loaded): Duration = Duration.between(loaded.at, clock.instant())

    private fun loadAndWait(month: YearMonth): List<CalendarEventView> = try {
        load(month).join()
    } catch (e: CompletionException) {
        throw e.cause ?: e
    }

    /** 이미 받고 있는 달이면 그 결과를 같이 기다린다 */
    private fun load(month: YearMonth): CompletableFuture<List<CalendarEventView>> {
        loading[month]?.let { return it }
        val started = CompletableFuture<List<CalendarEventView>>()
        loading.putIfAbsent(month, started)?.let { return it }
        executor.execute { fetch(month, started) }
        return started
    }

    private fun fetch(month: YearMonth, started: CompletableFuture<List<CalendarEventView>>) {
        try {
            val (first, last) = CalendarGrid.range(month)
            val events = calendarService.list(first.toString(), last.toString(), null)
            loaded[month] = Loaded(clock.instant(), events)
            loading.remove(month, started)
            started.complete(events)
        } catch (e: Throwable) {
            log.debug { "calendar load failed: ${e.message}" }
            loading.remove(month, started)
            started.completeExceptionally(e)
        }
    }

    companion object {
        val RELOAD_IN_BACKGROUND_AFTER: Duration = Duration.ofMinutes(1)

        val WAIT_FOR_RELOAD_AFTER: Duration = Duration.ofMinutes(30)
    }
}
