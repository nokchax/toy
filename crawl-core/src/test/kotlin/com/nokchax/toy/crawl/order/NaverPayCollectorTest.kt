package com.nokchax.toy.crawl.order

import com.nokchax.toy.common.domain.ledger.LedgerOrderSource
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.ZoneId
import java.time.ZonedDateTime

/** 브라우저 없이: 결제내역 한 줄 + 품목 → 질문에 다는 품목 요약 */
class NaverPayCollectorTest {
    private val collector = NaverPayCollector(Clock.system(ZoneId.of("Asia/Seoul")))
    private val payment = NaverPayment(
        id = "O2026112531985731",
        serviceType = "ORDER",
        merchant = "컬리N마트",
        name = "[만전김X컬리] 갓구운 만전김 16개입",
        amount = BigDecimal("20560"),
        paidAt = ZonedDateTime.parse("2026-11-25T21:15:28+09:00"),
        orderNo = "2026112590936111",
    )

    @Test
    fun `품목이 있으면 품목마다 이름 · 수량 · 금액`() {
        val order = collector.toOrder(
            payment,
            listOf(NaverOrderItem("갓구운 만전김 16개입", 1, BigDecimal("5390")), NaverOrderItem("반숙란 10구", 2, BigDecimal("13180"))),
        )

        assertThat(order.source).isEqualTo(LedgerOrderSource.NAVERPAY)
        assertThat(order.externalId).isEqualTo("O2026112531985731")
        assertThat(order.summary).isEqualTo("📦 네이버페이 컬리N마트: 갓구운 만전김 16개입 5,390원, 반숙란 10구 ×2 13,180원")
        assertThat(payment.hasItems).isTrue()
    }

    @Test
    fun `품목이 없으면 (외부 쇼핑몰 간편결제) 결제내역의 대표 이름과 금액`() {
        val simple = payment.copy(serviceType = "SIMPLE_PAYMENT", merchant = "휠라 온라인스토어", name = "체크 파자마 세트 외 1개", amount = BigDecimal("62000"), orderNo = null)

        assertThat(collector.toOrder(simple, emptyList()).summary).isEqualTo("📦 네이버페이 휠라 온라인스토어: 체크 파자마 세트 외 1개 62,000원")
        assertThat(simple.hasItems).isFalse()
    }
}
