package com.nokchax.toy.bot.ledger

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.jsonMapper
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.BadRequestException
import com.anthropic.errors.InternalServerException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.messages.Base64ImageSource
import com.anthropic.models.messages.ContentBlockParam
import com.anthropic.models.messages.Message
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.StructuredMessageCreateParams
import com.anthropic.models.messages.StructuredOutputConfig
import com.nokchax.toy.common.apilog.ApiCallLogService
import com.nokchax.toy.common.domain.apilog.ApiCallLog
import com.nokchax.toy.common.domain.apilog.ApiCallStatus
import com.nokchax.toy.common.domain.apilog.ApiProvider
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.ledger.item.ItemView
import com.nokchax.toy.common.ledger.item.NewItem
import com.nokchax.toy.common.ledger.item.PaymentInfo
import com.nokchax.toy.common.ledger.parse.NotificationTemplate
import com.nokchax.toy.common.ledger.template.TemplateDraft
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.format.DateTimeFormatter
import java.util.Base64

@ConfigurationProperties("toy.ledger.llm")
data class LedgerLlmProperties(
    /** Anthropic API 키. 비어 있으면 답을 해석하지 않는다 (원문은 남는다) */
    val apiKey: String = "",
    val model: String = "claude-opus-5-5",
    /** 짧은 답을 나누는 일이라 low 로 충분하다 */
    val effort: String = "low",
)

/**
 * Claude 로 답 · 수동 입력을 품목으로 바꾼다. 분류는 사람마다 다른 목록(ledger_categories)을 메시지에 넣어 그 안에서 고르게 한다.
 * 출력은 구조화된 출력(JSON 스키마)으로 받아서 파싱 실패가 없다.
 */
@Component
class ClaudeAnswerInterpreter(
    private val claude: ClaudeClient,
) : AnswerInterpreter {

    override val enabled: Boolean get() = claude.enabled

    override fun interpret(payment: PaymentInfo, answer: String, categories: List<Category>): List<NewItem> = claude.call("ledger.answer", answerParams(payment, answer, categories)).items.map { it.toNewItem() }

    /** 분류 목록은 사람마다 바뀌므로 시스템 프롬프트가 아니라 메시지에 넣는다 */
    private fun categoryBlock(categories: List<Category>) = categories.joinToString("\n", "<categories>\n", "\n</categories>\n") { "- ${it.label}" }

    private fun paymentBlock(payment: PaymentInfo) = buildString {
        appendLine("<payment>")
        appendLine("가맹점: ${payment.merchant}")
        appendLine("금액: ${payment.amount.toPlainString()} ${payment.currency}")
        appendLine("시각: ${payment.paidAt.format(TIME)}")
        payment.paymentMethod?.let { appendLine("결제수단: $it") }
        appendLine("</payment>")
    }

    private fun answerPrompt(payment: PaymentInfo, answer: String, categories: List<Category>) = buildString {
        append(categoryBlock(categories))
        append(paymentBlock(payment))
        appendLine("<answer>")
        appendLine(answer)
        append("</answer>")
    }

    private fun manualPrompt(text: String, categories: List<Category>) = "${categoryBlock(categories)}<message>\n$text\n</message>"

    private fun captionBlock(caption: String?) = caption?.takeIf { it.isNotBlank() }?.let { "<caption>\n$it\n</caption>" } ?: "<caption></caption>"

    override fun interpretManual(text: String, categories: List<Category>): ManualExpense? = claude.call("ledger.manual", manualParams(text, categories)).toExpense()

    override fun interpretImage(payment: PaymentInfo, jpeg: ByteArray, caption: String?, categories: List<Category>): List<NewItem> = claude.call("ledger.image", imageParams(payment, jpeg, caption, categories)).items.map { it.toNewItem() }

    override fun interpretManualImage(jpeg: ByteArray, caption: String?, categories: List<Category>): ManualExpense? = claude.call("ledger.manual-image", manualImageParams(jpeg, caption, categories)).toExpense()

    override fun revise(payment: PaymentInfo, current: List<ItemView>, request: String, categories: List<Category>): List<NewItem> = claude.call("ledger.revise", reviseParams(payment, current, request, categories)).items.map { it.toNewItem() }

    override fun guessCategory(merchant: String, categories: List<Category>): String? = claude.call("ledger.guess-category", guessParams(merchant, categories))
        .takeIf { it.confident && it.category.isNotBlank() }
        ?.category

    override fun draftTemplate(body: String, sender: String?): TemplateDraft = claude.call("ledger.template-draft", templateParams(body, sender)).toDraft()

    /** 원문은 보이지 않는 글자를 지운 그대로 넣는다 (템플릿이 이 원문 전체와 맞아야 한다) */
    internal fun templateParams(body: String, sender: String?) = claude.params(
        TEMPLATE_SYSTEM,
        listOf(ContentBlockParam.ofText("<sender>${sender ?: ""}</sender>\n<notification>\n${NotificationTemplate.normalize(body)}\n</notification>")),
        TemplateDraftOutput::class.java,
    )

    internal fun guessParams(merchant: String, categories: List<Category>) = claude.params(
        GUESS_SYSTEM,
        listOf(ContentBlockParam.ofText(categoryBlock(categories) + "<merchant>\n$merchant\n</merchant>")),
        GuessOutput::class.java,
    )

    /** 지금 품목: "- 마른오징어 ×1 | 81580원 | 식비 > 식재료 | " (이름 | 금액 | 분류 | 메모) */
    private fun itemsBlock(items: List<ItemView>) = items.joinToString("\n", "<items>\n", "\n</items>\n") {
        "- ${it.name} ×${it.quantity} | ${it.amount?.toPlainString()?.let { a -> "${a}원" } ?: "금액 모름"} | ${it.category.label} | ${it.memo ?: ""}"
    }

    internal fun reviseParams(payment: PaymentInfo, current: List<ItemView>, request: String, categories: List<Category>) = claude.params(
        REVISE_SYSTEM,
        listOf(ContentBlockParam.ofText(categoryBlock(categories) + paymentBlock(payment) + itemsBlock(current) + "<request>\n$request\n</request>")),
        ItemsOutput::class.java,
    )

    private fun ManualOutput.toExpense(): ManualExpense? {
        if (!expense || amount <= 0) return null
        return ManualExpense(merchant, BigDecimal.valueOf(amount), items.map { it.toNewItem() })
    }

    private fun image(jpeg: ByteArray) = ContentBlockParam.ofImage(
        Base64ImageSource.builder().mediaType(Base64ImageSource.MediaType.IMAGE_JPEG).data(Base64.getEncoder().encodeToString(jpeg)).build(),
    )

    internal fun answerParams(payment: PaymentInfo, answer: String, categories: List<Category>) = claude.params(ANSWER_SYSTEM, listOf(ContentBlockParam.ofText(answerPrompt(payment, answer, categories))), ItemsOutput::class.java)

    internal fun manualParams(text: String, categories: List<Category>) = claude.params(MANUAL_SYSTEM, listOf(ContentBlockParam.ofText(manualPrompt(text, categories))), ManualOutput::class.java)

    /** 사진은 글보다 앞에 둔다 */
    internal fun imageParams(payment: PaymentInfo, jpeg: ByteArray, caption: String?, categories: List<Category>) = claude.params(
        IMAGE_SYSTEM,
        listOf(image(jpeg), ContentBlockParam.ofText(categoryBlock(categories) + paymentBlock(payment) + captionBlock(caption))),
        ItemsOutput::class.java,
    )

    internal fun manualImageParams(jpeg: ByteArray, caption: String?, categories: List<Category>) = claude.params(
        MANUAL_IMAGE_SYSTEM,
        listOf(image(jpeg), ContentBlockParam.ofText(categoryBlock(categories) + captionBlock(caption))),
        ManualOutput::class.java,
    )

    companion object {
        private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        private val RULES = """
            품목 규칙:
            - 사람이 말한 품목만 만든다. 말하지 않은 품목을 지어내지 않는다.
            - name 은 짧은 한국어 이름 (줄임말은 풀어 쓴다: 아아 → 아이스 아메리카노).
            - quantity 는 말하지 않았으면 1.
            - amount 는 그 품목에 쓴 원화 금액. 말하지 않았으면 0 (나눠 계산하지 않는다).
            - category 는 <categories> 목록의 한 줄을 그대로 쓴다 (예: "식비 > 배달", "보험").
              가맹점이 배달 앱이면 배달, 식당이면 외식처럼 가맹점도 단서로 쓴다.
              데이트 · 회식 같은 목적 분류는 답에 그 단서(애인, 동료와 술 등)가 있을 때만 고른다.
            - memo 는 품목에 붙은 사정 (예: "동료 것", "선물"). 없으면 빈 문자열.
        """.trimIndent()

        private val ANSWER_SYSTEM = """
            카드 결제 하나에 대해 사람이 "무엇을 샀는지" 텔레그램으로 짧게 답했다.
            <payment> 는 결제 정보, <answer> 는 그 답이다. 답을 품목 목록으로 바꾼다.
            답이 품목이 아니라 메모뿐이면 (예: "회식"), 결제 전체를 품목 하나로 만들고 이름은 그 말로 한다.

            $RULES
        """.trimIndent()

        private val MANUAL_SYSTEM = """
            사람이 가계부 봇에게 질문 없이 글을 보냈다. 카드 알림이 오지 않은 지출(현금 등)을 직접 적은 것일 수 있다.
            예: "점심 김치찌개 9000원", "편의점 물 1500".
            지출이면 expense=true, merchant 에 가게 이름(모르면 품목을 대표하는 짧은 말), amount 에 총액(원), items 에 품목을 넣는다.
            금액이 없거나 지출이 아니면 (인사, 질문 등) expense=false, merchant 는 빈 문자열, amount 는 0, items 는 빈 목록.

            $RULES
        """.trimIndent()

        private val IMAGE_RULES = """
            사진 규칙:
            - 사진에 보이는 품목만 쓴다. 흐려서 읽을 수 없는 줄은 건너뛴다.
            - 할인 · 쿠폰 · 배달비 · 봉투 같은 줄은 품목으로 만들지 않는다 (배달비는 예외로 품목 "배달비" 로 둔다).
            - amount 는 사진에 적힌 그 품목의 원화 금액 (수량을 곱한 금액). 없으면 0.
            - <caption> 은 사진에 붙인 글. 누구 것인지 · 목적 같은 단서로 쓴다.
        """.trimIndent()

        private val IMAGE_SYSTEM = """
            카드 결제 하나에 대해 사람이 "무엇을 샀는지" 대신 영수증 · 주문 화면 사진을 텔레그램으로 보냈다.
            <payment> 는 결제 정보다. 사진에서 품목을 읽어 목록으로 만든다.
            사진 속 합계가 결제 금액과 달라도 (부분 결제, 나눠 결제 등) 사진의 품목을 쓴다.
            사진이 영수증 · 주문 화면이 아니면 사진에서 알 수 있는 것을 품목 하나로 만든다.

            $RULES

            $IMAGE_RULES
        """.trimIndent()

        private val REVISE_SYSTEM = """
            카드 결제 하나에 이미 품목이 정리돼 있다 (<items>, 한 줄에 이름 ×수량 | 금액 | 분류 | 메모).
            사람이 텔레그램으로 고쳐 달라고 했다 (<request>). 요청대로 고친 **전체** 품목 목록을 낸다.
            - 요청이 말하지 않은 품목은 이름 · 수량 · 금액 · 분류 · 메모를 그대로 둔다.
            - "빼줘" 는 그 품목을 목록에서 뺀다. "추가" 는 새 품목을 넣는다.
            - 분류를 바꾸라는 말이면 <categories> 목록의 한 줄로 바꾼다 (예: 마른오징어는 간식 → "식비 > 간식/카페").
            - 금액을 모르면 0.

            $RULES
        """.trimIndent()

        private val GUESS_SYSTEM = """
            카드 결제 알림에 찍힌 가게 이름(<merchant>)만 보고 가계부 분류를 하나 고른다. 사람은 무엇을 샀는지 답하지 않았다.
            - category 는 <categories> 목록의 한 줄을 그대로 쓴다 (예: "교통/차량 > 주유").
            - 이름에 업종이 드러나면 (주유소, 약국, 편의점, 카페, 병원, 마트, 택시 등) 그 업종으로 고르고 confident=true.
            - 잘 알려진 상호라 업종이 분명하면 (스타벅스, 쿠팡이츠, 넷플릭스 등) confident=true.
            - 이름만으로 업종을 알 수 없거나 (사람 이름, 결제 대행, 여러 업종을 파는 곳) 애매하면 confident=false, category 는 빈 문자열.
        """.trimIndent()

        private val TEMPLATE_SYSTEM = """
            폰이 보낸 알림(<notification>) 하나가 가계부의 어떤 알림 템플릿과도 맞지 않았다. 이 알림 형식의 템플릿 초안을 만든다.
            사람이 초안을 보고 승인하면 같은 형식의 알림은 이 템플릿으로 읽는다. <sender> 는 알림을 보낸 앱이다 (없으면 빈 칸).

            템플릿 문법 (pattern):
            - 알림 원문을 그대로 옮기고, 알림마다 바뀌는 부분만 변수로 바꾼다. 원문 전체가 맞아야 한다.
            - {amount} 금액 (숫자 · 쉼표 · 소수점만. "원", "₩", "달러" 같은 글자는 변수 밖에 그대로 둔다)
            - {merchant} 가맹점 (한 줄 안), {paymentMethod} 결제수단 (한 줄 안), {installments} "일시불" 또는 "3개월"
            - {datetime} 날짜와 시각 ("11/29 12:34", "12.03 11:21", "11월 29일 12:34"), {currency} 통화 (USD, 달러 등)
            - 그 밖의 {영문이름} 은 한 줄 안의 글자. paymentMethod 를 조합할 때 쓴다 (예: 원문 "하나1*2*체크승인" → pattern "하나{card}체크승인", paymentMethod "하나카드({card})")
            - {*} 는 아무 글자 (줄바꿈 포함, 버린다). 받는 사람 이름(홍*동), 누적 · 잔액, 머리말([Web발신], 연락처 이름 줄), 광고 문구처럼 알림마다 다르고 필요 없는 부분.
              {*} 바로 뒤에는 고정된 글자가 와야 한다 (변수끼리 붙이면 어디서 끊을지 모른다). 6개까지.
            - 공백 · 줄바꿈은 "공백 하나 이상" 으로 맞춘다. 원문에서 붙어 있는 글자는 붙여 쓴다 (예: "21,000원11/29" → "{amount}원{datetime}").
            - 같은 변수는 한 번만 쓴다. 중괄호 { } 는 변수에만 쓴다.
            - 같은 형식의 다른 알림(다른 가게 · 금액 · 날짜 · 카드)에도 맞도록, 바뀔 수 있는 값은 고정 글자로 남기지 않는다.

            결제 알림이면 payment=true. pattern 에 {amount} 와 {merchant} 가 꼭 있어야 한다.
            - kind: 승인 · 결제면 "APPROVAL", 승인 취소 · 환불이면 "CANCEL"
            - currency: 금액 통화가 늘 같은 외화면 그 코드 (예: "USD"), 원화이거나 {currency} 로 읽으면 빈 문자열
            - paymentMethod: {paymentMethod} 대신 조합 · 고정값으로 쓸 결제수단 (예: "하나카드({card})", "카카오페이"). {paymentMethod} 로 읽거나 없으면 빈 문자열
            - withdrawal: 은행 계좌 출금 알림이면 true (가맹점 자리에 받는 쪽)
            결제가 아닌 알림이면 (광고, 안내, 전자결재 승인, 배송 등) payment=false, kind "APPROVAL", 나머지는 빈 값.
              이때 pattern 은 같은 종류의 알림에 넓게 맞도록 특징이 되는 고정 글자만 남기고 나머지는 {*} 로 둔다 (예: "{*}전자결재{*}").
            name 은 사람이 알아볼 짧은 한국어 이름 (예: "하나카드 체크승인 문자", "카카오페이 결제 완료").
        """.trimIndent()

        private val MANUAL_IMAGE_SYSTEM = """
            사람이 가계부 봇에게 질문 없이 사진을 보냈다. 카드 알림이 오지 않은 지출(현금 등)의 영수증 · 주문 화면일 수 있다.
            영수증 · 주문 화면이면 expense=true, merchant 에 가게 이름, amount 에 결제한 총액(원, 할인 반영), items 에 품목을 넣는다.
            영수증 · 주문 화면이 아니거나 총액을 읽을 수 없으면 expense=false, merchant 는 빈 문자열, amount 는 0, items 는 빈 목록.

            $RULES

            $IMAGE_RULES
        """.trimIndent()
    }
}

/** 구조화된 출력 스키마. SDK 가 이 클래스에서 JSON 스키마를 만든다 */
data class ItemsOutput(
    val items: List<ItemOutput>,
)

data class GuessOutput(
    /** <categories> 의 한 줄. 모르면 빈 문자열 */
    val category: String,
    val confident: Boolean,
)

data class TemplateDraftOutput(
    val name: String,
    val pattern: String,
    val payment: Boolean,
    /** APPROVAL | CANCEL */
    val kind: String,
    /** 고정 통화 코드. 없으면 빈 문자열 */
    val currency: String,
    /** 조합 · 고정 결제수단 ("하나카드({card})"). 없으면 빈 문자열 */
    val paymentMethod: String,
    val withdrawal: Boolean,
) {
    fun toDraft() = TemplateDraft(
        name = name,
        pattern = pattern,
        fieldMappings = buildMap {
            if (payment && kind.equals("CANCEL", ignoreCase = true)) put("kind", "CANCEL")
            if (payment && currency.isNotBlank()) put("currency", currency.trim())
            if (payment && paymentMethod.isNotBlank()) put("paymentMethod", paymentMethod.trim())
            if (payment && withdrawal) put("withdrawal", "true")
        },
        isPayment = payment,
    )
}

data class ManualOutput(
    val expense: Boolean,
    val merchant: String,
    val amount: Long,
    val items: List<ItemOutput>,
)

data class ItemOutput(
    val name: String,
    val quantity: Int,
    val amount: Long,
    /** "식비 > 배달" 처럼 목록의 한 줄. 목록에 없는 이름이면 저장할 때 가장 가까운 분류로 맞춘다 */
    val category: String,
    val memo: String,
) {
    fun toNewItem() = NewItem(
        name = name,
        quantity = quantity,
        amount = BigDecimal.valueOf(amount).takeIf { amount > 0 },
        category = Category.parse(category),
        memo = memo.ifBlank { null },
    )
}
