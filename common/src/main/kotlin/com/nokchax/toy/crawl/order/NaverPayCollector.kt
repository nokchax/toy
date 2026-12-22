package com.nokchax.toy.crawl.order

import com.nokchax.toy.common.domain.ledger.LedgerOrderSource
import com.nokchax.toy.common.ledger.order.CollectedOrder
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.text.DecimalFormat
import java.time.Clock
import java.time.Instant
import java.time.ZonedDateTime

@Component
class NaverPayCollector(
    private val clock: Clock,
) {
    fun recentPayments(session: BrowserSession): List<NaverPayment> = items(session, HISTORY_URL, "결제내역 응답이 없음", "결제내역을 읽지 못함", LIST_SCRIPT).mapNotNull { it.toPayment() }

    fun orderItems(session: BrowserSession, orderNo: String): List<NaverOrderItem> = items(session, "$ORDER_DETAIL_URL$orderNo", "주문 상세 응답이 없음", "주문 상세를 읽지 못함", DETAIL_SCRIPT, orderNo).map { it.toOrderItem() }

    fun toOrder(payment: NaverPayment, items: List<NaverOrderItem>): CollectedOrder {
        val lines = items.ifEmpty { listOf(NaverOrderItem(payment.name, 1, payment.amount)) }.joinToString(", ") { it.line() }
        return CollectedOrder(
            source = LedgerOrderSource.NAVERPAY,
            externalId = payment.id,
            merchant = payment.merchant,
            amount = payment.amount,
            paidAt = payment.paidAt,
            summary = "📦 네이버페이 ${payment.merchant}: $lines",
        )
    }

    private fun items(session: BrowserSession, url: String, noResponse: String, unreadable: String, script: String, vararg args: Any): List<Map<*, *>> {
        session.open(url)
        if (session.url.contains(LOGIN_HOST)) throw OrderLoginRequiredException("네이버 로그인이 풀렸다")
        val result = session.script(script, *args) as? Map<*, *> ?: throw OrderReadException(noResponse)
        result["error"]?.let { throw OrderReadException("$unreadable: $it") }
        return (result["items"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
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

    private fun Map<*, *>.toOrderItem() = NaverOrderItem(
        name = this["name"]?.toString().orEmpty(),
        quantity = (this["quantity"] as? Number)?.toInt() ?: 1,
        amount = (this["amount"] as? Number)?.let { BigDecimal.valueOf(it.toLong()) },
    )

    private fun NaverOrderItem.line(): String = buildString {
        append(name)
        if (quantity > 1) append(" ×$quantity")
        amount?.let { append(" ${WON.format(it)}원") }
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

data class NaverPayment(
    val id: String,
    val serviceType: String,
    val merchant: String,
    val name: String,
    val amount: BigDecimal,
    val paidAt: ZonedDateTime,
    val orderNo: String?,
) {
    val hasItems: Boolean get() = serviceType == ORDER && orderNo != null

    companion object {
        private const val ORDER = "ORDER"
    }
}

data class NaverOrderItem(
    val name: String,
    val quantity: Int,
    val amount: BigDecimal?,
)

class OrderLoginRequiredException(message: String) : RuntimeException(message)

class OrderReadException(message: String) : RuntimeException(message)
