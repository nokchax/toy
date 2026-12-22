package com.nokchax.toy.crawler

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.notification.Notifier
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.ledger.order.LedgerOrderService
import com.nokchax.toy.common.ledger.order.OrderLookup
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.inJob
import com.nokchax.toy.common.logging.withLogFields
import com.nokchax.toy.crawl.fetch.FetchException
import com.nokchax.toy.crawl.order.BrowserSession
import com.nokchax.toy.crawl.order.NaverOrderItem
import com.nokchax.toy.crawl.order.NaverPayCollector
import com.nokchax.toy.crawl.order.NaverPayment
import com.nokchax.toy.crawl.order.OrderBrowser
import com.nokchax.toy.crawl.order.OrderLoginRequiredException
import com.nokchax.toy.crawl.order.OrderReadException
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime

@Component
class LedgerOrderJob(
    private val orderService: LedgerOrderService,
    private val browser: OrderBrowser,
    private val naverPay: NaverPayCollector,
    private val notifier: Notifier,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val log = KotlinLogging.logger {}
    private val chatId = toyProperties.ownerChatId

    private var loginNoticeAt: Instant? = null

    private var pausedUntil: Instant? = null

    @Scheduled(fixedDelayString = "\${toy.ledger.order.interval:60s}", initialDelayString = "\${toy.ledger.order.initial-delay:30s}")
    fun tick() {
        inJob("ledger-order") { matchDuePayments() }
    }

    fun matchDuePayments(): Int {
        if (!browser.enabled || chatId == 0L) return 0
        val now = clock.now()
        if (paused(now)) return 0
        val due = orderService.due(chatId, now)
        if (due.isEmpty()) return 0

        return try {
            browser.session { matchAll(it, due, now) }
        } catch (e: OrderLoginRequiredException) {
            log.warn { "네이버 로그인이 풀림. ${LOGIN_PAUSE.toMinutes()}분 쉼" }
            pausedUntil = now.toInstant().plus(LOGIN_PAUSE)
            notifyLoginRequired(now)
            0
        } catch (e: OrderReadException) {
            log.warn(e) { "네이버페이 주문내역을 읽지 못함" }
            0
        } catch (e: FetchException) {
            log.warn { "주문내역 브라우저 오류: ${e.message}" }
            0
        }
    }

    private fun paused(now: ZonedDateTime): Boolean = pausedUntil?.isAfter(now.toInstant()) == true

    private fun matchAll(session: BrowserSession, due: List<OrderLookup>, now: ZonedDateTime): Int {
        val payments = naverPay.recentPayments(session)
        val matched = due.count { lookup -> withLogFields(LogFields.TRANSACTION_ID to lookup.transactionId) { matchOne(session, payments, lookup, now) } }
        loginNoticeAt = null
        return matched
    }

    private fun matchOne(session: BrowserSession, payments: List<NaverPayment>, lookup: OrderLookup, now: ZonedDateTime): Boolean {
        val payment = findPayment(payments, lookup)
        if (payment == null) {
            orderService.missed(lookup, now)
            return false
        }
        val items = orderItems(session, payment)
        orderService.found(lookup, naverPay.toOrder(payment, items), now)
        log.info { "네이버페이 결제와 맞춤 (품목 ${items.size}개)" }
        return true
    }

    /** 다른 결제와 맞춘 적 없는 것 가운데 금액 · 시각이 맞는 네이버페이 결제 */
    private fun findPayment(payments: List<NaverPayment>, lookup: OrderLookup): NaverPayment? {
        val candidates = orderService.unused(chatId, payments.map { naverPay.toOrder(it, emptyList()) })
        val order = orderService.match(lookup, candidates) ?: return null
        return payments.first { it.id == order.externalId }
    }

    private fun orderItems(session: BrowserSession, payment: NaverPayment): List<NaverOrderItem> {
        val orderNo = payment.orderNo?.takeIf { payment.hasItems } ?: return emptyList()
        return runCatching { naverPay.orderItems(session, orderNo) }.getOrElse {
            log.warn(it) { "주문 상세의 품목을 읽지 못해 결제내역의 대표 이름으로 씀" }
            emptyList()
        }
    }

    private fun notifyLoginRequired(now: ZonedDateTime) {
        val last = loginNoticeAt
        if (last != null && Duration.between(last, now.toInstant()) < LOGIN_NOTICE_INTERVAL) return
        loginNoticeAt = now.toInstant()
        notifier.send(chatId, LOGIN_NOTICE)
    }

    companion object {
        private const val LOGIN_NOTICE = "🔐 네이버 로그인이 풀려서 네이버페이 주문내역으로 품목을 못 채우고 있다옹.\n" +
            "집에서 주문내역 브라우저(noVNC)로 다시 로그인해줘라옹. 그동안은 질문으로 물어본다옹"
        private val LOGIN_NOTICE_INTERVAL: Duration = Duration.ofHours(12)
        private val LOGIN_PAUSE: Duration = Duration.ofMinutes(30)
    }
}
