package com.nokchax.toy.external.web

import com.nokchax.toy.common.calendar.CalendarEventView
import com.nokchax.toy.common.calendar.CalendarService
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

/**
 * 캘린더 화면의 일정을 미리 받아 둔다. 구글 호출이 0.4초쯤 걸려 탭을 밀어 넘길 때 느리므로:
 * - 다른 탭(가계부 · 습관 · 크롤)을 열 때 이번 달 일정을 뒤에서 받아 둔다.
 * - 받아 둔 일정이 FRESH 보다 오래됐으면 일단 그것을 바로 쓰고 뒤에서 새로 받는다 (다음에 열 때 새 것).
 * - STALE 보다 오래됐거나 받아 둔 게 없으면 받을 때까지 기다린다. 받는 중이면 그 결과를 기다린다.
 * - 실패는 남겨 두지 않는다 (다음에 다시 부른다).
 */
@Component
class CalendarEvents(
    private val calendarService: CalendarService,
    private val clock: Clock,
) {
    private val executor = Executors.newVirtualThreadPerTaskExecutor()

    /** 받는 중인 것 */
    private val loading = ConcurrentHashMap<YearMonth, CompletableFuture<List<CalendarEventView>>>()

    /** 마지막으로 받은 것 */
    private val loaded = ConcurrentHashMap<YearMonth, Loaded>()

    private data class Loaded(val at: Instant, val events: List<CalendarEventView>)

    /** 그 달 달력(앞뒤 주 포함)의 일정 */
    fun of(month: YearMonth): List<CalendarEventView> {
        val last = loaded[month]
        if (last != null && age(last) < STALE) {
            if (age(last) >= FRESH) load(month)
            return last.events
        }
        return try {
            load(month).join()
        } catch (e: CompletionException) {
            throw e.cause ?: e
        }
    }

    /** 새로 받을 때가 됐으면 뒤에서 받아 둔다. 기다리지 않는다 */
    fun prefetch(month: YearMonth = YearMonth.now(clock)) {
        val last = loaded[month]
        if (last == null || age(last) >= FRESH) load(month)
    }

    private fun age(loaded: Loaded): Duration = Duration.between(loaded.at, clock.instant())

    /**
     * 받는 중이면 그것, 아니면 새로 받기 시작한다.
     * 맵을 고치는 람다(computeIfAbsent) 안에서 받기를 시작하지 않는다: 금방 끝나면 같은 맵을 지우다 Recursive update 가 난다.
     */
    private fun load(month: YearMonth): CompletableFuture<List<CalendarEventView>> {
        loading[month]?.let { return it }
        val started = CompletableFuture<List<CalendarEventView>>()
        loading.putIfAbsent(month, started)?.let { return it }
        val (first, last) = CalendarMonth.gridRange(month)
        executor.execute {
            try {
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
        return started
    }

    @PreDestroy
    fun close() = executor.close()

    companion object {
        /** 이보다 오래된 일정은 보여 주면서 뒤에서 새로 받는다 */
        val FRESH: Duration = Duration.ofMinutes(1)

        /** 이보다 오래된 일정은 보여 주지 않고 새로 받을 때까지 기다린다 */
        val STALE: Duration = Duration.ofMinutes(30)
    }
}
