package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.domain.ledger.LedgerCategory
import com.nokchax.toy.common.ledger.PaymentInfo
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.ZonedDateTime

/** API 를 부르지 않고 요청 본문만 만든다: 구조화된 출력 스키마가 SDK 에서 받아들여지는지, 프롬프트에 필요한 것이 들어가는지 */
class ClaudeAnswerInterpreterTest {
    private val interpreter = ClaudeAnswerInterpreter(LedgerLlmProperties(apiKey = "test"))
    private val payment = PaymentInfo("쿠팡이츠", BigDecimal("21000"), "KRW", ZonedDateTime.parse("2026-11-29T17:13:00+09:00"), "하나카드(0*3*)")

    @Test
    fun `답 해석 요청`() {
        val body = interpreter.answerParams(payment, "치킨이랑 콜라, 콜라는 동료꺼").toString()

        assertThat(body).contains("claude-opus-5-5", "쿠팡이츠", "21000", "치킨이랑 콜라, 콜라는 동료꺼", "low")
        // 분류는 enum 으로 스키마에 들어간다
        LedgerCategory.entries.forEach { assertThat(body).contains(it.name) }
    }

    @Test
    fun `수동 입력 해석 요청`() {
        assertThat(interpreter.manualParams("점심 김치찌개 9000원").toString()).contains("점심 김치찌개 9000원", "expense")
    }

    @Test
    fun `키가 없으면 꺼져 있다`() {
        assertThat(ClaudeAnswerInterpreter(LedgerLlmProperties()).enabled).isFalse()
        assertThat(interpreter.enabled).isTrue()
    }
}
