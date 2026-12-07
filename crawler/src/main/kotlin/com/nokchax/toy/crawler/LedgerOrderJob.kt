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

/**
 * 가계부 7단계: 카드 결제를 네이버페이 결제내역과 금액 · 시각으로 맞춘다.
 * 찾아볼 결제가 있을 때만 브라우저를 연다. 맞추면 품목 요약을 질문의 답으로 달고 (LedgerOrderService), 품목 · 분류는 bot 이 만든다.
 * 네이버 로그인은 주인 계정 하나라서 주인 채팅의 결제만 본다.
 */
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

    /** 로그인이 풀렸다고 마지막으로 알린 때 (같은 알림을 자주 보내지 않는다) */
    private var loginNoticeAt: Instant? = null

    /** 로그인이 풀리면 매분 브라우저를 열지 않도록 잠깐 쉰다 */
    private var pausedUntil: Instant? = null

    @Scheduled(fixedDelayString = "\${toy.ledger.order.interval:60s}", initialDelayString = "\${toy.ledger.order.initial-delay:30s}")
    fun tick() {
        inJob("ledger-order") { lookup() }
    }

    /** 맞춘 결제 수 */
    fun lookup(): Int {
        if (!browser.enabled || chatId == 0L) return 0
        val now = ZonedDateTime.now(clock)
        if (pausedUntil?.isAfter(now.toInstant()) == true) return 0
        val due = orderService.due(chatId, now)
        if (due.isEmpty()) return 0

        return try {
            browser.session { session ->
                val payments = naverPay.recentPayments(session)
                var matched = 0
                for (lookup in due) {
                    if (withLogFields(LogFields.TRANSACTION_ID to lookup.transactionId) { matchOne(session, payments, lookup, now) }) matched++
                }
                loginNoticeAt = null
                matched
            }
        } catch (e: OrderLoginRequiredException) {
            // 찾아본 횟수는 쓰지 않는다. 다시 로그인하면 이어서 찾는다 (그동안 질문은 그대로 나간다)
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

    /** 결제 하나를 주문내역과 맞춘다. 맞췄으면 true, 못 찾으면 다음 때를 잡고 false */
    private fun matchOne(session: BrowserSession, payments: List<NaverPayment>, lookup: OrderLookup, now: ZonedDateTime): Boolean {
        val candidates = orderService.unused(chatId, payments.map { naverPay.toOrder(it, emptyList()) })
        val order = orderService.match(lookup, candidates)
        if (order == null) {
            orderService.missed(lookup, now)
            return false
        }
        val payment = payments.first { it.id == order.externalId }
        // 네이버 주문이면 상세에서 품목마다. 읽지 못하면 결제내역의 대표 이름으로
        val items = if (payment.hasItems) {
            runCatching { naverPay.orderItems(session, payment.orderNo!!) }.getOrElse {
                log.warn(it) { "주문 상세의 품목을 읽지 못해 결제내역의 대표 이름으로 씀" }
                emptyList()
            }
        } else {
            emptyList()
        }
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
