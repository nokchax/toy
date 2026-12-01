package com.nokchax.toy.external.web

import com.nokchax.toy.common.calendar.CalendarEventView
import com.nokchax.toy.common.calendar.CalendarService
import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.annotation.PreDestroy
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

private val log = KotlinLogging.logger {}

/**
 * 캘린더 화면의 일정을 미리 받아 둔다. 구글 호출이 0.4초쯤 걸려 탭을 밀어 넘길 때 느리므로,
 * 다른 탭(가계부 · 크롤)을 열 때 이번 달을, 캘린더를 열 때 앞뒤 달을 뒤에서 받아 두고 잠깐(FRESH) 쓴다.
 * 받는 중이면 그 결과를 기다린다. 실패는 남겨 두지 않는다 (다음에 다시 부른다).
 */
@Component
class CalendarEvents(
    private val calendarService: CalendarService,
    private val clock: Clock,
) {
    private val executor = Executors.newVirtualThreadPerTaskExecutor()
    private val loads = ConcurrentHashMap<YearMonth, Load>()

    private class Load(val startedAt: Instant, val future: CompletableFuture<List<CalendarEventView>>)

    /** 그 달 달력(앞뒤 주 포함)의 일정. 미리 받아 둔 게 있으면 그것 */
    fun of(month: YearMonth): List<CalendarEventView> = try {
        load(month).join()
    } catch (e: CompletionException) {
        throw e.cause ?: e
    }

    /** 뒤에서 받아 둔다. 기다리지 않는다 */
    fun prefetch(month: YearMonth = YearMonth.now(clock)) {
        load(month)
    }

    private fun load(month: YearMonth): CompletableFuture<List<CalendarEventView>> = loads.compute(month) { _, existing ->
        val now = clock.instant()
        if (existing != null && existing.usable(now)) {
            existing
        } else {
            val (first, last) = CalendarMonth.gridRange(month)
            Load(now, CompletableFuture.supplyAsync({ fetch(first, last) }, executor))
        }
    }!!.future

    private fun Load.usable(now: Instant): Boolean = when {
        !future.isDone -> true
        future.isCompletedExceptionally -> false
        else -> Duration.between(startedAt, now) < FRESH
    }

    private fun fetch(first: LocalDate, last: LocalDate): List<CalendarEventView> = try {
        calendarService.list(first.toString(), last.toString(), null)
    } catch (e: RuntimeException) {
        log.debug { "calendar prefetch failed: ${e.message}" }
        throw e
    }

    @PreDestroy
    fun close() = executor.close()

    companion object {
        /** 미리 받은 일정을 쓰는 시간. 봇으로 일정을 바꾼 뒤 이만큼은 예전 것이 보일 수 있다 */
        val FRESH: Duration = Duration.ofMinutes(1)
    }
}
