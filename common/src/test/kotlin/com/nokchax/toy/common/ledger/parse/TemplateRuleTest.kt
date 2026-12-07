package com.nokchax.toy.common.ledger.parse

import com.nokchax.toy.common.ledger.parse.NotificationFixture.RECEIVED_AT
import com.nokchax.toy.common.ledger.parse.NotificationFixture.rule
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource

class TemplateRuleTest {
    @ParameterizedTest(name = "{0} {1} → {2}")
    @MethodSource("invalidRules")
    fun `결제 템플릿에 금액 · 가맹점이 없거나 field_mappings 가 틀리면 이유를 말한다`(pattern: String, mappings: String?, reason: String) {
        assertThatThrownBy { rule(pattern, mappings) }.isInstanceOf(InvalidTemplateException::class.java).hasMessageContaining(reason)
    }

    @Test
    fun `결제가 아닌 템플릿은 금액 · 가맹점이 없어도 된다`() {
        // 결제가 아닌 템플릿은 금액 · 가맹점이 없어도 된다
        assertThat(rule("{*}전자결재{*}", isPayment = false).isPayment).isFalse()
    }

    @Test
    fun `field_mappings 는 key=value 줄로 읽고 쓴다`() {
        val mappings = TemplateRule.parseMappings(" paymentMethod = 하나카드({card}) \n\nkind=CANCEL")

        assertThat(mappings).isEqualTo(mapOf("paymentMethod" to "하나카드({card})", "kind" to "CANCEL"))
        assertThat(TemplateRule.formatMappings(mappings)).isEqualTo("paymentMethod=하나카드({card})\nkind=CANCEL")
        assertThat(TemplateRule.formatMappings(emptyMap())).isNull()
    }

    @Test
    fun `예시 원문을 읽어 보면 결제 정보를, 결제가 아닌 템플릿이면 null 을 준다`() {
        val payment = rule("₩{amount} 결제 완료\n{merchant}").readSample("₩4,000 결제 완료\n순김밥", RECEIVED_AT)

        assertThat(payment?.merchant).isEqualTo("순김밥")
        assertThat(rule("{*}전자결재{*}", isPayment = false).readSample("전자결재 승인", RECEIVED_AT)).isNull()
        assertThatThrownBy { rule("₩{amount} 결제 완료\n{merchant}").readSample("택배가 도착했습니다", RECEIVED_AT) }
            .isInstanceOf(TemplateMismatchException::class.java).hasMessageContaining("맞지 않는다")
    }

    companion object {
        @JvmStatic
        fun invalidRules(): List<Arguments> = listOf(
            arguments("{merchant} 결제", null, "{amount}"),
            arguments("{amount}원 결제", null, "{merchant}"),
            arguments("{amount}원 {merchant}", "store=스타벅스", "field_mappings"),
        )
    }
}
