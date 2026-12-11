package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.apilog.ApiCallLogService
import com.nokchax.toy.common.domain.apilog.ApiCallStatus
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.ChatDirection
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.ledger.chat.ChatLine
import com.nokchax.toy.common.ledger.item.ItemView
import com.nokchax.toy.common.ledger.item.PaymentInfo
import com.nokchax.toy.common.ledger.query.TransactionView
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import java.math.BigDecimal
import java.time.ZonedDateTime
import java.util.Base64

class ClaudeAnswerInterpreterTest {
    private val logService = mock(ApiCallLogService::class.java)
    private val claude = ClaudeClient(LedgerLlmProperties(apiKey = "test"), logService)
    private val interpreter = ClaudeAnswerInterpreter(claude)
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
    fun `가게 이름 분류 추정 요청에 가게 이름 · 분류 목록이 들어간다`() {
        assertThat(interpreter.guessParams("풍덕천주유소", categories).toString()).contains("<merchant>\n풍덕천주유소\n</merchant>", "- 교통", "confident")
    }

    @Test
    fun `템플릿 초안 요청에 보낸 앱 · 원문(보이지 않는 글자 제거)이 들어가고, 출력은 field_mappings 로 바뀐다`() {
        val params = interpreter.templateParams("⁨하나카드⁩\r\n하나1*2*체크승인 홍*동 4,000원12/02 18:02 순김밥", "com.samsung.android.messaging", categories).toString()
        assertThat(params).contains("- 식비 > 배달", "REFUND", "<sender>com.samsung.android.messaging</sender>", "<notification>\n하나카드\n하나1*2*체크승인", "withdrawal", "{*}")

        val draft = TemplateDraftOutput("하나 체크", "{*}하나{card}체크승인 {*} {amount}원{datetime} {merchant}", true, "CANCEL", "", "하나카드({card})", false, "", "").toDraft()
        assertThat(draft.fieldMappings).isEqualTo(mapOf("kind" to "CANCEL", "paymentMethod" to "하나카드({card})"))
        assertThat(TemplateDraftOutput("광고", "{*}광고{*}", false, "APPROVAL", "USD", "x", true, "가게", "식비").toDraft().fieldMappings).isEmpty()
    }

    @Test
    fun `환급 초안은 가게 이름이 없어도 고정 이름 · 뺄 분류를 field_mappings 로 낸다`() {
        val draft = TemplateDraftOutput("K-패스 환급금", "{*}환급금 {amount}원{*}", true, "REFUND", "", "", false, "K-패스", "교통/차량 > 대중교통").toDraft()

        assertThat(draft.fieldMappings).isEqualTo(mapOf("kind" to "REFUND", "merchant" to "K-패스", "category" to "교통/차량 > 대중교통"))
    }

    @Test
    fun `LLM 이 낸 분류 이름을 대분류 · 소분류로 나눈다`() {
        assertThat(ItemOutput("치킨", 1, 0, "식비 > 배달", "").toNewItem().category).isEqualTo(Category("식비", "배달"))
        assertThat(ItemOutput("버스", 1, 0, "교통", "").toNewItem().category).isEqualTo(Category("교통"))
    }

    @Test
    fun `호출 기록에 요청 본문 JSON 이 남고 사진 base64 는 길이만 남는다`() {
        val jpeg = ByteArray(600) { it.toByte() }
        val entry = claude.logEntry("ledger.image", interpreter.imageParams(payment, jpeg, "콜라는 동료꺼", categories), System.nanoTime(), error = IllegalStateException("연결 끊김"))

        assertThat(entry.operation).isEqualTo("ledger.image")
        assertThat(entry.model).isEqualTo("claude-opus-5-5")
        assertThat(entry.status).isEqualTo(ApiCallStatus.FAILED)
        assertThat(entry.error).isEqualTo("IllegalStateException: 연결 끊김")
        assertThat(entry.requestBody).contains("\"model\":\"claude-opus-5-5\"", "콜라는 동료꺼", "\"data\":\"(base64 800자 생략)\"")
        assertThat(entry.requestBody).doesNotContain(Base64.getEncoder().encodeToString(jpeg))
        assertThat(entry.responseBody).isNull()
    }

    @Test
    fun `처리 방법 고르기 - 스키마가 SDK 에서 받아들여지고, 답장 · 질문 · 최근 결제 · 대화 · 글이 들어간다`() {
        val now = ZonedDateTime.parse("2026-11-30T16:10:00+09:00")
        val payment = TransactionView(
            id = 7, paidAt = now.minusHours(1), amount = BigDecimal("2026"), currency = "KRW", amountKrw = BigDecimal("2026"), fxRate = null,
            merchant = "정산서", paymentMethod = "법인카드", installmentMonths = 0, canceledAt = now, rawMessageId = 10,
            questionStatus = LedgerQuestionStatus.SKIPPED, answer = null, source = LedgerTransactionSource.NOTIFICATION, category = null, items = emptyList(), tags = listOf("공주여행"),
        )
        val context = RouteContext(
            text = "방금 것 그냥 삭제해줘",
            now = now,
            replyTo = null,
            openQuestions = emptyList(),
            recentPayments = listOf(payment),
            conversation = listOf(ChatLine(ChatDirection.OUT, "💳 정산서 2,026원\n뭘 샀는지", 469, null, 7, now.minusMinutes(50))),
        )

        val body = ClaudeMessageRouter(claude).routeParams(context).toString()

        assertThat(body).contains("<reply_to>답장 아님</reply_to>", "결제 #7 · 11-30 15:10 · 정산서 2,026원 · 태그 #공주여행", "카드 취소됨", "[11-30 15:20] 봇 메시지#469 (결제 #7): 💳 정산서 2,026원 / 뭘 샀는지", "<message>\n방금 것 그냥 삭제해줘\n</message>", "FIND_DELETE")
    }

    @Test
    fun `키가 없으면 꺼져 있다`() {
        assertThat(ClaudeAnswerInterpreter(ClaudeClient(LedgerLlmProperties(), logService)).enabled).isFalse()
        assertThat(interpreter.enabled).isTrue()
    }
}
