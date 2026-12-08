package com.nokchax.toy.crawler

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.notification.NotificationMessage
import com.nokchax.toy.common.domain.notification.NotificationRepository
import com.nokchax.toy.common.domain.notification.NotificationsEnqueued
import com.nokchax.toy.common.ledger.order.LedgerOrderService
import com.nokchax.toy.common.ledger.order.OrderLookup
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.inJob
import com.nokchax.toy.common.logging.withLogFields
import com.nokchax.toy.crawl.fetch.FetchException
import com.nokchax.toy.crawl.order.BrowserSession
import com.nokchax.toy.crawl.order.NaverPayCollector
import com.nokchax.toy.crawl.order.NaverPayment
import com.nokchax.toy.crawl.order.OrderBrowser
import com.nokchax.toy.crawl.order.OrderLoginRequiredException
import com.nokchax.toy.crawl.order.OrderReadException
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.context.ApplicationEventPublisher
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
    private val notificationRepository: NotificationRepository,
    private val eventPublisher: ApplicationEventPublisher,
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
        val now = ZonedDateTime.now(clock)
        if (pausedUntil?.isAfter(now.toInstant()) == true) return 0
        val due = orderService.due(chatId, now)
        if (due.isEmpty()) return 0

        return try {
            browser.session { session ->
                val payments = naverPay.recentPayments(session)
                val matched = due.count { lookup -> withLogFields(LogFields.TRANSACTION_ID to lookup.transactionId) { matchOne(session, payments, lookup, now) } }
                loginNoticeAt = null
                matched
            }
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

    private fun matchOne(session: BrowserSession, payments: List<NaverPayment>, lookup: OrderLookup, now: ZonedDateTime): Boolean {
        val candidates = orderService.unused(chatId, payments.map { naverPay.toOrder(it, emptyList()) })
        val order = orderService.match(lookup, candidates)
        if (order == null) {
            orderService.missed(lookup, now)
            return false
        }
        val payment = payments.first { it.id == order.externalId }
        val items = payment.orderNo?.takeIf { payment.hasItems }?.let { orderNo ->
            runCatching { naverPay.orderItems(session, orderNo) }.getOrElse {
                log.warn(it) { "주문 상세의 품목을 읽지 못해 결제내역의 대표 이름으로 씀" }
                emptyList()
            }
        }.orEmpty()
        orderService.found(lookup, naverPay.toOrder(payment, items), now)
        log.info { "네이버페이 결제와 맞춤 (품목 ${items.size}개)" }
        return true
    }

    private fun notifyLoginRequired(now: ZonedDateTime) {
        val last = loginNoticeAt
        if (last != null && Duration.between(last, now.toInstant()) < LOGIN_NOTICE_INTERVAL) return
        loginNoticeAt = now.toInstant()
        notificationRepository.save(
            NotificationMessage(
                chatId,
                "🔐 네이버 로그인이 풀려서 네이버페이 주문내역으로 품목을 못 채우고 있다옹.\n" +
                    "집에서 주문내역 브라우저(noVNC)로 다시 로그인해줘라옹. 그동안은 질문으로 물어본다옹",
                nextAttemptAt = now,
            ),
        )
        eventPublisher.publishEvent(NotificationsEnqueued)
    }

    companion object {
        private val LOGIN_NOTICE_INTERVAL: Duration = Duration.ofHours(12)
        private val LOGIN_PAUSE: Duration = Duration.ofMinutes(30)
    }
}
