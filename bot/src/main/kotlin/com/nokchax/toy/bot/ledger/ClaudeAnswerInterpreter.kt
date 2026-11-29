package com.nokchax.toy.bot.ledger

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.BadRequestException
import com.anthropic.errors.InternalServerException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.StructuredOutputConfig
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.ledger.NewItem
import com.nokchax.toy.common.ledger.PaymentInfo
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.format.DateTimeFormatter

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
) : AnswerInterpreter {
    private val log = KotlinLogging.logger {}

    private val client: AnthropicClient by lazy { AnthropicOkHttpClient.builder().apiKey(properties.apiKey).build() }

    override val enabled: Boolean get() = properties.apiKey.isNotBlank()

    override fun interpret(payment: PaymentInfo, answer: String, categories: List<Category>): List<NewItem> = call(ANSWER_SYSTEM, answerPrompt(payment, answer, categories), ItemsOutput::class.java).items.map { it.toNewItem() }

    /** 분류 목록은 사람마다 바뀌므로 시스템 프롬프트가 아니라 메시지에 넣는다 */
    private fun categoryBlock(categories: List<Category>) = categories.joinToString("\n", "<categories>\n", "\n</categories>\n") { "- ${it.label}" }

    private fun answerPrompt(payment: PaymentInfo, answer: String, categories: List<Category>) = buildString {
        append(categoryBlock(categories))
        appendLine("<payment>")
        appendLine("가맹점: ${payment.merchant}")
        appendLine("금액: ${payment.amount.toPlainString()} ${payment.currency}")
        appendLine("시각: ${payment.paidAt.format(TIME)}")
        payment.paymentMethod?.let { appendLine("결제수단: $it") }
        appendLine("</payment>")
        appendLine("<answer>")
        appendLine(answer)
        append("</answer>")
    }

    private fun manualPrompt(text: String, categories: List<Category>) = "${categoryBlock(categories)}<message>\n$text\n</message>"

    override fun interpretManual(text: String, categories: List<Category>): ManualExpense? {
        val output = call(MANUAL_SYSTEM, manualPrompt(text, categories), ManualOutput::class.java)
        if (!output.expense || output.amount <= 0) return null
        return ManualExpense(output.merchant, BigDecimal.valueOf(output.amount), output.items.map { it.toNewItem() })
    }

    /** 요청 본문. 구조화된 출력 스키마가 잘못되면 여기서 바로 실패한다 (테스트에서 확인) */
    internal fun <T : Any> params(system: String, userMessage: String, type: Class<T>) = MessageCreateParams.builder()
        .model(properties.model)
        .maxTokens(MAX_TOKENS)
        .system(system)
        .addUserMessage(userMessage)
        .outputConfig(StructuredOutputConfig.builder<T>().format(type).effort(OutputConfig.Effort.of(properties.effort)).build())
        .build()

    internal fun answerParams(payment: PaymentInfo, answer: String, categories: List<Category>) = params(ANSWER_SYSTEM, answerPrompt(payment, answer, categories), ItemsOutput::class.java)

    internal fun manualParams(text: String, categories: List<Category>) = params(MANUAL_SYSTEM, manualPrompt(text, categories), ManualOutput::class.java)

    private fun <T : Any> call(system: String, userMessage: String, type: Class<T>): T {
        val params = params(system, userMessage, type)

        val response = try {
            client.messages().create(params)
        } catch (e: RateLimitException) {
            throw InterpretException("요청 한도 초과: ${e.message}", retryable = true, e)
        } catch (e: InternalServerException) {
            throw InterpretException("Claude 서버 오류: ${e.message}", retryable = true, e)
        } catch (e: UnauthorizedException) {
            throw InterpretException("API 키 오류 (401): 키를 확인해줘라옹", retryable = true, e, configError = true)
        } catch (e: PermissionDeniedException) {
            throw InterpretException("API 권한 오류 (403): 키 권한 · 모델 접근을 확인해줘라옹", retryable = true, e, configError = true)
        } catch (e: BadRequestException) {
            // 크레딧이 떨어지면 400 으로 온다. 충전하면 다시 된다
            if (e.message?.contains("credit balance", ignoreCase = true) == true) {
                throw InterpretException("API 크레딧 부족 (400): 충전해줘라옹", retryable = true, e, configError = true)
            }
            throw InterpretException("요청 오류 (400): ${e.message}", retryable = false, e)
        } catch (e: AnthropicServiceException) {
            // 404 · 422 등: 다시 보내도 같다
            throw InterpretException("요청 오류 (${e.statusCode()}): ${e.message}", retryable = false, e)
        } catch (e: AnthropicIoException) {
            throw InterpretException("연결 오류: ${e.message}", retryable = true, e)
        }

        when (response.stopReason().orElse(null)) {
            StopReason.REFUSAL -> throw InterpretException("Claude 가 답을 거절함", retryable = false)
            StopReason.MAX_TOKENS -> throw InterpretException("응답이 길어서 잘림", retryable = false)
            else -> Unit
        }
        log.debug { "ledger llm usage: ${response.usage()}" }
        return response.content().firstNotNullOfOrNull { it.text().orElse(null)?.text() }
            ?: throw InterpretException("응답에 결과가 없음", retryable = true)
    }

    companion object {
        private const val MAX_TOKENS = 4096L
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
