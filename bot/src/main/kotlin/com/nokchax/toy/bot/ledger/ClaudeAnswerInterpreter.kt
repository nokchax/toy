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
import com.nokchax.toy.common.ledger.ItemView
import com.nokchax.toy.common.ledger.NewItem
import com.nokchax.toy.common.ledger.PaymentInfo
import io.github.oshai.kotlinlogging.KotlinLogging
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
    private val properties: LedgerLlmProperties,
    private val apiCallLogService: ApiCallLogService,
) : AnswerInterpreter {
    private val log = KotlinLogging.logger {}

    private val client: AnthropicClient by lazy { AnthropicOkHttpClient.builder().apiKey(properties.apiKey).build() }

    override val enabled: Boolean get() = properties.apiKey.isNotBlank()

    override fun interpret(payment: PaymentInfo, answer: String, categories: List<Category>): List<NewItem> = call("ledger.answer", answerParams(payment, answer, categories)).items.map { it.toNewItem() }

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

    override fun interpretManual(text: String, categories: List<Category>): ManualExpense? = call("ledger.manual", manualParams(text, categories)).toExpense()

    override fun interpretImage(payment: PaymentInfo, jpeg: ByteArray, caption: String?, categories: List<Category>): List<NewItem> = call("ledger.image", imageParams(payment, jpeg, caption, categories)).items.map { it.toNewItem() }

    override fun interpretManualImage(jpeg: ByteArray, caption: String?, categories: List<Category>): ManualExpense? = call("ledger.manual-image", manualImageParams(jpeg, caption, categories)).toExpense()

    override fun revise(payment: PaymentInfo, current: List<ItemView>, request: String, categories: List<Category>): List<NewItem> = call("ledger.revise", reviseParams(payment, current, request, categories)).items.map { it.toNewItem() }

    /** 지금 품목: "- 마른오징어 ×1 | 81580원 | 식비 > 식재료 | " (이름 | 금액 | 분류 | 메모) */
    private fun itemsBlock(items: List<ItemView>) = items.joinToString("\n", "<items>\n", "\n</items>\n") {
        "- ${it.name} ×${it.quantity} | ${it.amount?.toPlainString()?.let { a -> "${a}원" } ?: "금액 모름"} | ${it.category.label} | ${it.memo ?: ""}"
    }

    internal fun reviseParams(payment: PaymentInfo, current: List<ItemView>, request: String, categories: List<Category>) = params(
        REVISE_SYSTEM,
        listOf(ContentBlockParam.ofText(categoryBlock(categories) + paymentBlock(payment) + itemsBlock(current) + "<request>\n$request\n</request>")),
        ItemsOutput::class.java,
    )

    private fun ManualOutput.toExpense(): ManualExpense? {
        if (!expense || amount <= 0) return null
        return ManualExpense(merchant, BigDecimal.valueOf(amount), items.map { it.toNewItem() })
    }

    /** 요청 본문. 구조화된 출력 스키마가 잘못되면 여기서 바로 실패한다 (테스트에서 확인) */
    internal fun <T : Any> params(system: String, content: List<ContentBlockParam>, type: Class<T>) = MessageCreateParams.builder()
        .model(properties.model)
        .maxTokens(MAX_TOKENS)
        .system(system)
        .addUserMessageOfContentBlockParams(content)
        .outputConfig(StructuredOutputConfig.builder<T>().format(type).effort(OutputConfig.Effort.of(properties.effort)).build())
        .build()

    private fun image(jpeg: ByteArray) = ContentBlockParam.ofImage(
        Base64ImageSource.builder().mediaType(Base64ImageSource.MediaType.IMAGE_JPEG).data(Base64.getEncoder().encodeToString(jpeg)).build(),
    )

    internal fun answerParams(payment: PaymentInfo, answer: String, categories: List<Category>) = params(ANSWER_SYSTEM, listOf(ContentBlockParam.ofText(answerPrompt(payment, answer, categories))), ItemsOutput::class.java)

    internal fun manualParams(text: String, categories: List<Category>) = params(MANUAL_SYSTEM, listOf(ContentBlockParam.ofText(manualPrompt(text, categories))), ManualOutput::class.java)

    /** 사진은 글보다 앞에 둔다 */
    internal fun imageParams(payment: PaymentInfo, jpeg: ByteArray, caption: String?, categories: List<Category>) = params(
        IMAGE_SYSTEM,
        listOf(image(jpeg), ContentBlockParam.ofText(categoryBlock(categories) + paymentBlock(payment) + captionBlock(caption))),
        ItemsOutput::class.java,
    )

    internal fun manualImageParams(jpeg: ByteArray, caption: String?, categories: List<Category>) = params(
        MANUAL_IMAGE_SYSTEM,
        listOf(image(jpeg), ContentBlockParam.ofText(categoryBlock(categories) + captionBlock(caption))),
        ManualOutput::class.java,
    )

    /** operation: api_call_logs 에 남길 이름 (ledger.answer 등) */
    private fun <T : Any> call(operation: String, params: StructuredMessageCreateParams<T>): T {
        val started = System.nanoTime()
        val response = try {
            client.messages().create(params)
        } catch (e: AnthropicServiceException) {
            apiCallLogService.record(logEntry(operation, params, started, error = e))
            throw failure(e)
        } catch (e: AnthropicIoException) {
            apiCallLogService.record(logEntry(operation, params, started, error = e))
            throw InterpretException("연결 오류: ${e.message}", retryable = true, e)
        }
        apiCallLogService.record(logEntry(operation, params, started, response = response.rawMessage))

        when (response.stopReason().orElse(null)) {
            StopReason.REFUSAL -> throw InterpretException("Claude 가 답을 거절함", retryable = false)
            StopReason.MAX_TOKENS -> throw InterpretException("응답이 길어서 잘림", retryable = false)
            else -> Unit
        }
        log.debug { "ledger llm usage: ${response.usage()}" }
        return response.content().firstNotNullOfOrNull { it.text().orElse(null)?.text() }
            ?: throw InterpretException("응답에 결과가 없음", retryable = true)
    }

    private fun failure(e: AnthropicServiceException): InterpretException = when (e) {
        is RateLimitException -> InterpretException("요청 한도 초과: ${e.message}", retryable = true, e)

        is InternalServerException -> InterpretException("Claude 서버 오류: ${e.message}", retryable = true, e)

        is UnauthorizedException -> InterpretException("API 키 오류 (401): 키를 확인해줘라옹", retryable = true, e, configError = true)

        is PermissionDeniedException -> InterpretException("API 권한 오류 (403): 키 권한 · 모델 접근을 확인해줘라옹", retryable = true, e, configError = true)

        // 크레딧이 떨어지면 400 으로 온다. 충전하면 다시 된다
        is BadRequestException -> if (e.message?.contains("credit balance", ignoreCase = true) == true) {
            InterpretException("API 크레딧 부족 (400): 충전해줘라옹", retryable = true, e, configError = true)
        } else {
            InterpretException("요청 오류 (400): ${e.message}", retryable = false, e)
        }

        // 404 · 422 등: 다시 보내도 같다
        else -> InterpretException("요청 오류 (${e.statusCode()}): ${e.message}", retryable = false, e)
    }

    /** 요청 · 응답 기록. 사진 base64 는 길이만 남긴다 */
    internal fun logEntry(operation: String, params: StructuredMessageCreateParams<*>, started: Long, response: Message? = null, error: Exception? = null): ApiCallLog {
        val usage = response?.usage()
        val service = error as? AnthropicServiceException
        return ApiCallLog(
            provider = ApiProvider.ANTHROPIC,
            operation = operation,
            model = properties.model,
            status = if (error == null) ApiCallStatus.SUCCESS else ApiCallStatus.FAILED,
            httpStatus = service?.statusCode(),
            requestBody = ApiCallLogService.stripBase64(JSON.writeValueAsString(requestBody(params.rawParams))),
            responseBody = response?.let { JSON.writeValueAsString(it) } ?: service?.body()?.let { JSON.writeValueAsString(it) },
            error = error?.let { "${it.javaClass.simpleName}: ${it.message}" },
            inputTokens = usage?.inputTokens(),
            outputTokens = usage?.outputTokens(),
            cacheReadInputTokens = usage?.cacheReadInputTokens()?.orElse(null),
            cacheCreationInputTokens = usage?.cacheCreationInputTokens()?.orElse(null),
            durationMs = (System.nanoTime() - started) / NANOS_PER_MILLI,
        )
    }

    /** 보낸 본문 (SDK 의 Body 는 밖에서 못 꺼내서, 이 클래스가 쓰는 필드로 다시 만든다. 값이 없는 필드는 빠진다) */
    private fun requestBody(params: MessageCreateParams): Map<String, Any> = mapOf(
        "model" to params._model(),
        "max_tokens" to params._maxTokens(),
        "system" to params._system(),
        "messages" to params._messages(),
        "output_config" to params._outputConfig(),
    ).filterValues { !it.isMissing() } + params._additionalBodyProperties()

    companion object {
        private const val MAX_TOKENS = 4096L
        private const val NANOS_PER_MILLI = 1_000_000L

        /** SDK 의 요청 · 응답 클래스를 SDK 와 같은 설정으로 JSON 으로 쓴다 */
        private val JSON = jsonMapper()
        private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        private val RULES = """
            품목 규칙:
            - 사람이 말한 품목만 만든다. 말하지 않은 품목을 지어내지 않는다.
            - name 은 짧은 한국어 이름 (줄임말은 풀어 쓴다: 아아 → 아이스 아메리카노).
            - quantity 는 말하지 않았으면 1.
            - amount 는 그 품목에 쓴 원화 금액. 말하지 않았으면 0 (나눠 계산하지 않는다).
            - category 는 <categories> 목록의 한 줄을 그대로 쓴다 (예: "식비 > 배달", "교통").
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
