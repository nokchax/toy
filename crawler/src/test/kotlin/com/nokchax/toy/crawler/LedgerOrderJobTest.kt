package com.nokchax.toy.crawler

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.ledger.LedgerOrderSource
import com.nokchax.toy.common.domain.notification.Notifier
import com.nokchax.toy.common.ledger.order.CollectedOrder
import com.nokchax.toy.common.ledger.order.LedgerOrderService
import com.nokchax.toy.common.ledger.order.OrderLookup
import com.nokchax.toy.crawl.fetch.FetchException
import com.nokchax.toy.crawl.order.BrowserSession
import com.nokchax.toy.crawl.order.NaverOrderItem
import com.nokchax.toy.crawl.order.NaverPayCollector
import com.nokchax.toy.crawl.order.NaverPayment
import com.nokchax.toy.crawl.order.OrderBrowser
import com.nokchax.toy.crawl.order.OrderLoginRequiredException
import com.nokchax.toy.crawl.order.OrderReadException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockingDetails
import org.mockito.Mockito.`when`
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class LedgerOrderJobTest {
    private class MovingClock(var now: Instant, private val zone: ZoneId = ZoneId.of("Asia/Seoul")) : Clock() {
        override fun instant(): Instant = now

        override fun getZone(): ZoneId = zone

        override fun withZone(zone: ZoneId): Clock = MovingClock(now, zone)
    }

    private val clock = MovingClock(Instant.parse("2026-12-01T03:00:00Z"))
    private val paidAt: ZonedDateTime = ZonedDateTime.now(clock).minusMinutes(2)
    private val lookup = OrderLookup(7, CHAT, BigDecimal(5000), paidAt)
    private val payment = NaverPayment("p1", "ORDER", "가게", "커피 외 1개", BigDecimal(5000), paidAt, "o1")
    private val items = listOf(NaverOrderItem("커피", 1, BigDecimal(5000)))
    private val bare = order("대표 이름")
    private val detailed = order("품목까지")

    private val orderService = mock(LedgerOrderService::class.java)
    private val naverPay = mock(NaverPayCollector::class.java)
    private val notifier = mock(Notifier::class.java)
    private val session = mock(BrowserSession::class.java)
    private var browserEnabled = true
    private val browser = mock(OrderBrowser::class.java) { call ->
        when (call.method.name) {
            "getEnabled" -> browserEnabled
            "session" -> call.getArgument<(BrowserSession) -> Any?>(0)(session)
            else -> null
        }
    }
    private val job = LedgerOrderJob(orderService, browser, naverPay, notifier, clock, ToyProperties(ownerChatId = CHAT))

    @BeforeEach
    fun setUp() {
        `when`(orderService.due(CHAT, clock.now())).thenReturn(listOf(lookup))
        `when`(naverPay.recentPayments(session)).thenReturn(listOf(payment))
        `when`(naverPay.toOrder(payment, emptyList())).thenReturn(bare)
        `when`(naverPay.toOrder(payment, items)).thenReturn(detailed)
        `when`(naverPay.orderItems(session, "o1")).thenReturn(items)
        `when`(orderService.unused(CHAT, listOf(bare))).thenReturn(listOf(bare))
        `when`(orderService.match(lookup, listOf(bare))).thenReturn(bare)
    }

    @Test
    fun `맞는 주문을 찾으면 품목까지 읽어 남긴다`() {
        assertThat(job.matchDuePayments()).isEqualTo(1)

        assertThat(calls(orderService, "found")).containsExactly(listOf(lookup, detailed, clock.now()))
    }

    @Test
    fun `주문 상세를 읽지 못하면 대표 이름으로 남긴다`() {
        `when`(naverPay.orderItems(session, "o1")).thenThrow(OrderReadException("HTTP 500"))

        assertThat(job.matchDuePayments()).isEqualTo(1)

        assertThat(calls(orderService, "found")).containsExactly(listOf(lookup, bare, clock.now()))
    }

    @Test
    fun `맞는 주문이 없으면 못 찾은 것으로 남긴다`() {
        `when`(orderService.match(lookup, listOf(bare))).thenReturn(null)

        assertThat(job.matchDuePayments()).isZero()

        assertThat(calls(orderService, "missed")).containsExactly(listOf(lookup, clock.now()))
        assertThat(calls(orderService, "found")).isEmpty()
    }

    @Test
    fun `로그인이 풀리면 30분 쉬고, 알림은 12시간에 한 번만 보낸다`() {
        `when`(naverPay.recentPayments(session)).thenThrow(OrderLoginRequiredException("네이버 로그인이 풀렸다"))

        assertThat(job.matchDuePayments()).isZero()
        assertThat(calls(notifier, "send")).hasSize(1)
        assertThat(calls(notifier, "send").single().take(2)).containsExactly(CHAT, LOGIN_NOTICE)

        assertThat(readsAfter(Duration.ofMinutes(29))).isEqualTo(1)
        assertThat(readsAfter(Duration.ofMinutes(1))).isEqualTo(2)
        assertThat(calls(notifier, "send")).hasSize(1)

        readsAfter(Duration.ofHours(12))
        assertThat(calls(notifier, "send")).hasSize(2)
    }

    @Test
    fun `주문내역이나 브라우저 오류는 알리지 않고 다음에 다시 한다`() {
        `when`(naverPay.recentPayments(session)).thenThrow(OrderReadException("응답이 없음")).thenThrow(FetchException("연결 실패"))

        assertThat(job.matchDuePayments()).isZero()
        assertThat(job.matchDuePayments()).isZero()

        assertThat(calls(notifier, "send")).isEmpty()
    }

    @Test
    fun `브라우저가 꺼져 있거나 찾을 결제가 없으면 브라우저를 열지 않는다`() {
        `when`(orderService.due(CHAT, clock.now())).thenReturn(emptyList())
        assertThat(job.matchDuePayments()).isZero()
        browserEnabled = false
        assertThat(job.matchDuePayments()).isZero()

        assertThat(calls(naverPay, "recentPayments")).isEmpty()
    }

    private fun readsAfter(passed: Duration): Int {
        clock.now += passed
        `when`(orderService.due(CHAT, clock.now())).thenReturn(listOf(lookup))
        job.matchDuePayments()
        return calls(naverPay, "recentPayments").size
    }

    private fun calls(mock: Any, method: String): List<List<Any?>> = mockingDetails(mock).invocations.filter { it.method.name == method }.map { it.arguments.toList() }

    private fun order(summary: String) = CollectedOrder(LedgerOrderSource.NAVERPAY, "p1", "가게", BigDecimal(5000), paidAt, summary)

    private fun Clock.now(): ZonedDateTime = ZonedDateTime.now(this)

    companion object {
        private const val CHAT = 100L
        private const val LOGIN_NOTICE = "🔐 네이버 로그인이 풀려서 네이버페이 주문내역으로 품목을 못 채우고 있다옹.\n집에서 주문내역 브라우저(noVNC)로 다시 로그인해줘라옹. 그동안은 질문으로 물어본다옹"
    }
}
