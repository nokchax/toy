package com.nokchax.toy.common.ledger

import com.nokchax.toy.common.exception.BotException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** 템플릿 문법: {변수} → 정규식, 원문 전체와 맞추기, field_mappings */
class NotificationTemplateTest {
    private val receivedAt = ZonedDateTime.of(2026, 11, 29, 12, 35, 0, 0, ZoneId.of("Asia/Seoul"))

    private fun rule(pattern: String, mappings: String? = null, isPayment: Boolean = true) = TemplateRule.of(1, "테스트", pattern, mappings, isPayment)

    private fun read(rule: TemplateRule, body: String) = NotificationParser.parse(body, receivedAt, "app", emptyList(), listOf(rule))

    @Test
    fun `변수 값을 꺼내고, 공백 · 줄바꿈은 공백 하나 이상으로 본다`() {
        val template = NotificationTemplate.compile("₩{amount} 결제 완료\n{merchant}")

        assertThat(template.match("₩4,000 결제 완료\n순김밥")).isEqualTo(mapOf("amount" to "4,000", "merchant" to "순김밥"))
        assertThat(template.match("₩4,000   결제 완료 순 김밥")).isEqualTo(mapOf("amount" to "4,000", "merchant" to "순 김밥"))
        assertThat(template.match("₩4,000결제 완료\n순김밥")).isNull()
    }

    @Test
    fun `원문 전체가 맞아야 하고, 남는 부분은 와일드카드로 받는다`() {
        assertThat(NotificationTemplate.compile("₩{amount} 결제 완료 {merchant}").match("[광고] ₩4,000 결제 완료 순김밥")).isNull()
        assertThat(NotificationTemplate.compile("{*}₩{amount} 결제 완료 {merchant}").match("[광고] ₩4,000 결제 완료 순김밥")).containsEntry("merchant", "순김밥")
    }

    @Test
    fun `보이지 않는 글자와 CR 은 지우고 맞춘다`() {
        val template = NotificationTemplate.compile("출금 {amount}원 {merchant} {paymentMethod} {datetime}")

        assertThat(template.match("⁨출금⁩\n400,000원 홍길동 입출금(1234)\r\n11.29 11:21"))
            .isEqualTo(mapOf("amount" to "400,000", "merchant" to "홍길동", "paymentMethod" to "입출금(1234)", "datetime" to "11.29 11:21"))
    }

    @Test
    fun `field_mappings 는 고정값과 변수 조합을 쓴다`() {
        val p = read(rule("{*}하나{card}체크승인 {*} {amount}원{*}{datetime} {merchant}", "paymentMethod=하나카드({card})\nkind=CANCEL"), "하나1*2*체크승인 홍*동 4,000원12/02 18:02 순김밥")
            as ParseResult.Payment

        assertThat(p.paymentMethod).isEqualTo("하나카드(1*2*)")
        assertThat(p.kind).isEqualTo(PaymentKind.CANCEL)
        assertThat(p.paidAt).isEqualTo(receivedAt.withMonth(12).withDayOfMonth(2).withHour(18).withMinute(2).withSecond(0).minusYears(1))
        assertThat(p.templateId).isEqualTo(1)
    }

    @Test
    fun `통화는 금액 힌트 · {currency} · 고정값 순서로 정하고, 없으면 원화`() {
        assertThat((read(rule("{amount:usd} 결제 {merchant}"), "12.99 결제 NETFLIX") as ParseResult.Payment).currency).isEqualTo("USD")
        assertThat((read(rule("{currency} {amount} 결제 {merchant}"), "JPY 1,200 결제 로손") as ParseResult.Payment).currency).isEqualTo("JPY")
        assertThat((read(rule("{amount} {currency} 결제 {merchant}"), "5.50 달러 결제 ANTHROPIC") as ParseResult.Payment).currency).isEqualTo("USD")
        assertThat((read(rule("{amount} 결제 {merchant}", "currency=EUR"), "9.99 결제 SPOTIFY") as ParseResult.Payment).currency).isEqualTo("EUR")
        assertThat((read(rule("{amount}원 결제 {merchant}"), "9,000원 결제 김밥천국") as ParseResult.Payment).currency).isEqualTo("KRW")
    }

    @Test
    fun `할부는 {installments}, 없으면 원문의 N개월, 그것도 없으면 일시불`() {
        assertThat((read(rule("{amount}원({installments}) {merchant}"), "120,000원(3개월) 오늘의집") as ParseResult.Payment).installmentMonths).isEqualTo(3)
        assertThat((read(rule("{amount}원{*} {merchant}"), "1,250,000원 03개월 쿠팡") as ParseResult.Payment).installmentMonths).isEqualTo(3)
        assertThat((read(rule("{amount}원 결제 {merchant}"), "9,000원 결제 김밥천국") as ParseResult.Payment).installmentMonths).isZero()
    }

    @Test
    fun `결제가 아닌 템플릿에 맞으면 NotPayment`() {
        assertThat(read(rule("{*}전자결재{*}", isPayment = false), "카카오그룹 전자결재시스템\n요청한 결재 문서가 승인완료 되었습니다."))
            .isEqualTo(ParseResult.NotPayment("결제가 아닌 형식 (템플릿 #1 테스트)"))
    }

    @Test
    fun `잘못된 템플릿은 이유를 말한다`() {
        assertThatThrownBy { NotificationTemplate.compile("{amount 결제") }.isInstanceOf(BotException::class.java).hasMessageContaining("닫히지")
        assertThatThrownBy { NotificationTemplate.compile("{amount} } 결제") }.isInstanceOf(BotException::class.java).hasMessageContaining("짝 없는")
        assertThatThrownBy { NotificationTemplate.compile("{amount} {amount}") }.isInstanceOf(BotException::class.java).hasMessageContaining("두 번")
        assertThatThrownBy { NotificationTemplate.compile("{금액}원") }.isInstanceOf(BotException::class.java).hasMessageContaining("영문")
        assertThatThrownBy { rule("{merchant} 결제") }.isInstanceOf(BotException::class.java).hasMessageContaining("{amount}")
        assertThatThrownBy { rule("{amount}원 결제") }.isInstanceOf(BotException::class.java).hasMessageContaining("{merchant}")
        assertThatThrownBy { rule("{amount}원 {merchant}", "store=스타벅스") }.isInstanceOf(BotException::class.java).hasMessageContaining("field_mappings")
        // 결제가 아닌 템플릿은 금액 · 가맹점이 없어도 된다
        assertThat(rule("{*}전자결재{*}", isPayment = false).isPayment).isFalse()
    }
}
