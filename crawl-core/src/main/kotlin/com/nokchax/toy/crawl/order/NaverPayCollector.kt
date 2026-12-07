package com.nokchax.toy.crawl.order

import com.nokchax.toy.common.domain.ledger.LedgerOrderSource
import com.nokchax.toy.common.ledger.order.CollectedOrder
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.text.DecimalFormat
import java.time.Clock
import java.time.Instant
import java.time.ZonedDateTime

/**
 * 네이버페이 결제내역 읽기 (docs/ledger-plan.md "네이버페이에서 읽는 곳").
 * 화면 글자가 아니라 페이지가 쓰는 JSON 을 브라우저 안에서 불러, 필요한 필드만 골라 받는다 (배송지 · 연락처는 받지 않는다).
 */
@Component
class NaverPayCollector(
    private val clock: Clock,
) {
    /** 결제내역 첫 페이지 (최근 결제부터). 로그인이 풀렸으면 OrderLoginRequiredException */
    fun recentPayments(session: BrowserSession): List<NaverPayment> {
        session.open(HISTORY_URL)
        if (session.url.contains(LOGIN_HOST)) throw OrderLoginRequiredException("네이버 로그인이 풀렸다")
        val result = session.script(LIST_SCRIPT) as? Map<*, *> ?: throw OrderReadException("결제내역 응답이 없음")
        result["error"]?.let { throw OrderReadException("결제내역을 읽지 못함: $it") }
        return (result["items"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().mapNotNull { it.toPayment() }
    }

    /** 네이버 주문(ORDER)의 품목. 주문 상세 페이지를 연다 */
    fun orderItems(session: BrowserSession, orderNo: String): List<NaverOrderItem> {
        session.open("$ORDER_DETAIL_URL$orderNo")
        if (session.url.contains(LOGIN_HOST)) throw OrderLoginRequiredException("네이버 로그인이 풀렸다")
        val result = session.script(DETAIL_SCRIPT, orderNo) as? Map<*, *> ?: throw OrderReadException("주문 상세 응답이 없음")
        result["error"]?.let { throw OrderReadException("주문 상세를 읽지 못함: $it") }
        return (result["items"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().map {
            NaverOrderItem(
                name = it["name"]?.toString().orEmpty(),
                quantity = (it["quantity"] as? Number)?.toInt() ?: 1,
                amount = (it["amount"] as? Number)?.let { n -> BigDecimal.valueOf(n.toLong()) },
            )
        }
    }

    /** 질문의 답으로 다는 품목 요약. 품목이 있으면 품목마다 이름 · 수량 · 금액 */
    fun toOrder(payment: NaverPayment, items: List<NaverOrderItem>): CollectedOrder {
        val lines = items.ifEmpty { listOf(NaverOrderItem(payment.name, 1, payment.amount)) }
            .joinToString(", ") { item ->
                buildString {
                    append(item.name)
                    if (item.quantity > 1) append(" ×${item.quantity}")
                    item.amount?.let { append(" ${WON.format(it)}원") }
                }
            }
        return CollectedOrder(
            source = LedgerOrderSource.NAVERPAY,
            externalId = payment.id,
            merchant = payment.merchant,
            amount = payment.amount,
            paidAt = payment.paidAt,
            summary = "📦 네이버페이 ${payment.merchant}: $lines",
        )
    }

    private fun Map<*, *>.toPayment(): NaverPayment? {
        val id = this["id"]?.toString()?.takeIf { it.isNotBlank() } ?: return null
        val millis = (this["date"] as? Number)?.toLong()?.takeIf { it > 0 } ?: return null
        val amount = (this["amount"] as? Number)?.toLong()?.takeIf { it > 0 } ?: return null
        return NaverPayment(
            id = id,
            serviceType = this["serviceType"]?.toString().orEmpty(),
            merchant = this["merchant"]?.toString().orEmpty(),
            name = this["name"]?.toString().orEmpty(),
            amount = BigDecimal.valueOf(amount),
            paidAt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(millis), clock.zone),
            orderNo = this["orderNo"]?.toString()?.takeIf { it.isNotBlank() },
        )
    }

    companion object {
        private const val HISTORY_URL = "https://pay.naver.com/pc/history"
        private const val ORDER_DETAIL_URL = "https://orders.pay.naver.com/order/status/"
        private const val LOGIN_HOST = "nid.naver.com"
        private val WON = DecimalFormat("#,##0")

        /** 결제 목록 JSON (Next.js 페이지 데이터). buildId 는 네이버가 배포할 때마다 바뀌어 페이지에서 읽는다 */
        private const val LIST_SCRIPT = """
            const done = arguments[arguments.length - 1];
            (async () => {
              const buildId = window.__NEXT_DATA__ && window.__NEXT_DATA__.buildId;
              if (!buildId) return done({ error: 'buildId 없음' });
              const r = await fetch('/_next/data/' + buildId + '/pc/history.json?page=1', { credentials: 'include' });
              if (r.status !== 200) return done({ error: 'HTTP ' + r.status });
              const json = await r.json();
              const items = [];
              const queries = (json.pageProps && json.pageProps.dehydratedState && json.pageProps.dehydratedState.queries) || [];
              for (const q of queries) {
                const pages = (q.state && q.state.data && q.state.data.pages) || [];
                for (const p of pages) for (const it of (p.items || [])) {
                  const a = it.additionalData || {};
                  const product = it.product || {};
                  items.push({
                    id: String(it._id || ''),
                    serviceType: String(it.serviceType || ''),
                    merchant: String(it.merchantName || ''),
                    name: String(product.name || ''),
                    amount: Number(a.orderAmount != null ? a.orderAmount : (product.price || 0)),
                    date: Number(it.date || 0),
                    orderNo: a.orderNo ? String(a.orderNo) : null,
                  });
                }
              }
              done({ items });
            })().catch(e => done({ error: String(e) }));
        """

        /** 주문 상세 JSON 에서 품목 이름 · 수량 · 금액만 */
        private const val DETAIL_SCRIPT = """
            const done = arguments[arguments.length - 1];
            fetch('/orderApi/orderSheet/detail/?orderNo=' + encodeURIComponent(arguments[0]), { credentials: 'include' })
              .then(r => r.status !== 200 ? done({ error: 'HTTP ' + r.status }) : r.json().then(json => {
                const orders = (json.result && json.result.productOrders) || [];
                done({ items: orders.map(o => ({ name: String(o.productName || ''), quantity: Number(o.orderQuantity || 1), amount: Number(o.orderAmount || 0) })) });
              }))
              .catch(e => done({ error: String(e) }));
        """
    }
}

/** 결제내역 한 줄. serviceType: ORDER(네이버 주문, 상세에 품목) · SIMPLE_PAYMENT(외부 쇼핑몰) · CONTENTS */
data class NaverPayment(
    val id: String,
    val serviceType: String,
    val merchant: String,
    val name: String,
    val amount: BigDecimal,
    val paidAt: ZonedDateTime,
    val orderNo: String?,
) {
    val hasItems: Boolean get() = serviceType == "ORDER" && orderNo != null
}

data class NaverOrderItem(
    val name: String,
    val quantity: Int,
    val amount: BigDecimal?,
)

/** 로그인이 풀려 로그인 페이지로 돌아갔다. 사람이 다시 로그인해야 한다 */
class OrderLoginRequiredException(message: String) : RuntimeException(message)

/** 응답 형식이 바뀌었거나 읽지 못했다 */
class OrderReadException(message: String) : RuntimeException(message)
