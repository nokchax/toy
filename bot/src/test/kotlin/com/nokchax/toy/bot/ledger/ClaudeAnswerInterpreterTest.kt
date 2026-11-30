package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.apilog.ApiCallLogService
import com.nokchax.toy.common.domain.apilog.ApiCallStatus
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.ledger.ItemView
import com.nokchax.toy.common.ledger.PaymentInfo
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import java.math.BigDecimal
import java.time.ZonedDateTime
import java.util.Base64

/** API 를 부르지 않고 요청 본문만 만든다: 구조화된 출력 스키마가 SDK 에서 받아들여지는지, 프롬프트에 필요한 것이 들어가는지 */
class ClaudeAnswerInterpreterTest {
    private val logService = mock(ApiCallLogService::class.java)
    private val interpreter = ClaudeAnswerInterpreter(LedgerLlmProperties(apiKey = "test"), logService)
    private val payment = PaymentInfo("쿠팡이츠", BigDecimal("21000"), "KRW", ZonedDateTime.parse("2026-11-29T17:13:00+09:00"), "하나카드(0*3*)")
    private val categories = listOf(Category("식비", "배달"), Category("식비", "데이트"), Category("교통"))

    @Test
    fun `답 해석 요청에 결제 정보 · 답 · 분류 목록이 들어간다`() {
        val body = interpreter.answerParams(payment, "치킨이랑 콜라, 콜라는 동료꺼", categories).toString()

        assertThat(body).contains("claude-opus-5-5", "쿠팡이츠", "21000", "치킨이랑 콜라, 콜라는 동료꺼", "low")
        assertThat(body).contains("- 식비 > 배달", "- 식비 > 데이트", "- 교통")
    }

    @Test
    fun `수동 입력 해석 요청`() {
        assertThat(interpreter.manualParams("점심 김치찌개 9000원", categories).toString()).contains("점심 김치찌개 9000원", "expense", "- 식비 > 배달")
    }

    @Test
    fun `사진 해석 요청에 사진(base64 JPEG)이 글보다 앞에, 결제 정보 · 사진 글 · 분류 목록이 들어간다`() {
        val jpeg = byteArrayOf(-1, -40, -1, -32)
        val body = interpreter.imageParams(payment, jpeg, "콜라는 동료꺼", categories).toString()

        assertThat(body).contains("image/jpeg", "/9j/4A==", "쿠팡이츠", "<caption>\n콜라는 동료꺼\n</caption>", "- 식비 > 배달")
        assertThat(body.indexOf("/9j/4A==")).isLessThan(body.indexOf("<categories>"))

        assertThat(interpreter.manualImageParams(jpeg, null, categories).toString()).contains("image/jpeg", "<caption></caption>", "expense")
    }

    @Test
    fun `품목 고치기 요청에 지금 품목 · 고칠 말 · 분류 목록이 들어간다`() {
        val current = listOf(ItemView("마른오징어", 1, BigDecimal("81580"), Category("식비", "식재료"), null))
        val body = interpreter.reviseParams(payment, current, "마른오징어는 간식이야", categories).toString()

        assertThat(body).contains("- 마른오징어 ×1 | 81580원 | 식비 > 식재료 | ", "<request>\n마른오징어는 간식이야\n</request>", "- 식비 > 배달", "쿠팡이츠")
    }

    @Test
    fun `LLM 이 낸 분류 이름을 대분류 · 소분류로 나눈다`() {
        assertThat(ItemOutput("치킨", 1, 0, "식비 > 배달", "").toNewItem().category).isEqualTo(Category("식비", "배달"))
        assertThat(ItemOutput("버스", 1, 0, "교통", "").toNewItem().category).isEqualTo(Category("교통"))
    }

    @Test
    fun `호출 기록에 요청 본문 JSON 이 남고 사진 base64 는 길이만 남는다`() {
        val jpeg = ByteArray(600) { it.toByte() }
        val entry = interpreter.logEntry("ledger.image", interpreter.imageParams(payment, jpeg, "콜라는 동료꺼", categories), System.nanoTime(), error = IllegalStateException("연결 끊김"))

        assertThat(entry.operation).isEqualTo("ledger.image")
        assertThat(entry.model).isEqualTo("claude-opus-5-5")
        assertThat(entry.status).isEqualTo(ApiCallStatus.FAILED)
        assertThat(entry.error).isEqualTo("IllegalStateException: 연결 끊김")
        assertThat(entry.requestBody).contains("\"model\":\"claude-opus-5-5\"", "콜라는 동료꺼", "\"data\":\"(base64 800자 생략)\"")
        assertThat(entry.requestBody).doesNotContain(Base64.getEncoder().encodeToString(jpeg))
        assertThat(entry.responseBody).isNull()
    }

    @Test
    fun `키가 없으면 꺼져 있다`() {
        assertThat(ClaudeAnswerInterpreter(LedgerLlmProperties(), logService).enabled).isFalse()
        assertThat(interpreter.enabled).isTrue()
    }
}
