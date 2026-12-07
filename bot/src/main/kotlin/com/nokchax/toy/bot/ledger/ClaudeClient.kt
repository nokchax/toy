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
import org.springframework.stereotype.Component

/**
 * Claude 호출 공통: 구조화된 출력 요청을 만들고, 보내고, api_call_logs 에 기록하고, 실패를 InterpretException 으로 바꾼다.
 * 답 해석(ClaudeAnswerInterpreter) · 일반 글 처리 방법 고르기(ClaudeMessageRouter)가 같이 쓴다.
 */
@Component
class ClaudeClient(
    private val properties: LedgerLlmProperties,
    private val apiCallLogService: ApiCallLogService,
) {
    private val client: AnthropicClient by lazy { AnthropicOkHttpClient.builder().apiKey(properties.apiKey).build() }

    val enabled: Boolean get() = properties.apiKey.isNotBlank()

    /** 요청 본문. 구조화된 출력 스키마가 잘못되면 여기서 바로 실패한다 (테스트에서 확인) */
    fun <T : Any> params(system: String, content: List<ContentBlockParam>, type: Class<T>): StructuredMessageCreateParams<T> = MessageCreateParams.builder()
        .model(properties.model)
        .maxTokens(MAX_TOKENS)
        .system(system)
        .addUserMessageOfContentBlockParams(content)
        .outputConfig(StructuredOutputConfig.builder<T>().format(type).effort(OutputConfig.Effort.of(properties.effort)).build())
        .build()

    fun <T : Any> params(system: String, text: String, type: Class<T>): StructuredMessageCreateParams<T> = params(system, listOf(ContentBlockParam.ofText(text)), type)

    /** operation: api_call_logs 에 남길 이름 (ledger.answer 등) */
    fun <T : Any> call(operation: String, params: StructuredMessageCreateParams<T>): T {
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
    }
}
