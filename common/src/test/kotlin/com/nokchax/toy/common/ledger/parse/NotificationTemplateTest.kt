package com.nokchax.toy.common.ledger.parse

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource

/** 템플릿 문법: {변수} → 정규식, 원문 전체와 맞추기 (field_mappings 는 TemplateRuleTest) */
class NotificationTemplateTest {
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

    @ParameterizedTest(name = "{0} → {1}")
    @MethodSource("invalidPatterns")
    fun `잘못된 템플릿은 이유를 말한다`(pattern: String, reason: String) {
        assertThatThrownBy { NotificationTemplate.compile(pattern) }.isInstanceOf(InvalidTemplateException::class.java).hasMessageContaining(reason)
    }

    companion object {
        @JvmStatic
        fun invalidPatterns(): List<Arguments> = listOf(
            arguments("{amount 결제", "닫히지"),
            arguments("{amount} } 결제", "짝 없는"),
            arguments("{amount} {amount}", "두 번"),
            arguments("{금액}원", "영문"),
        )
    }
}
