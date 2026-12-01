package com.nokchax.toy.common.apilog

import com.nokchax.toy.common.domain.apilog.ApiCallLog
import com.nokchax.toy.common.domain.apilog.ApiCallStatus
import com.nokchax.toy.common.domain.apilog.ApiProvider
import org.springframework.http.HttpRequest
import org.springframework.http.client.ClientHttpRequestExecution
import org.springframework.http.client.ClientHttpRequestInterceptor
import org.springframework.http.client.ClientHttpResponse
import java.io.IOException

/**
 * RestClient(`@HttpExchange`) 로 부르는 외부 API 호출을 api_call_logs 에 한 건씩 남긴다. 본문만 남기고 헤더(토큰)는 남기지 않는다.
 * 응답 본문을 읽고 나서도 호출한 쪽이 다시 읽어야 하므로 BufferingClientHttpRequestFactory 와 함께 쓴다.
 * 토큰 발급처럼 본문 자체가 비밀인 호출에는 붙이지 않는다.
 */
class ApiCallLogInterceptor(
    private val provider: ApiProvider,
    /** 무슨 호출인지 (예: events.list). 주소에 개인 정보(캘린더 id 등)가 있을 수 있어 주소 대신 이름으로 남긴다 */
    private val operation: (HttpRequest) -> String,
    private val record: (ApiCallLog) -> Unit,
) : ClientHttpRequestInterceptor {
    override fun intercept(request: HttpRequest, body: ByteArray, execution: ClientHttpRequestExecution): ClientHttpResponse {
        val started = System.nanoTime()
        val requestBody = body.toString(Charsets.UTF_8)
        val response = try {
            execution.execute(request, body)
        } catch (e: IOException) {
            record(entry(request, requestBody, null, null, "${e.javaClass.simpleName}: ${e.message}", started))
            throw e
        }
        val status = response.statusCode.value()
        val responseBody = runCatching { response.body.readAllBytes().toString(Charsets.UTF_8) }.getOrNull()
        record(entry(request, requestBody, status, responseBody, if (status >= 400) "HTTP $status" else null, started))
        return response
    }

    private fun entry(request: HttpRequest, requestBody: String, status: Int?, responseBody: String?, error: String?, started: Long) = ApiCallLog(
        provider = provider,
        operation = operation(request),
        model = null,
        status = if (error == null) ApiCallStatus.SUCCESS else ApiCallStatus.FAILED,
        httpStatus = status,
        requestBody = requestBody,
        responseBody = responseBody?.ifEmpty { null },
        error = error,
        inputTokens = null,
        outputTokens = null,
        cacheReadInputTokens = null,
        cacheCreationInputTokens = null,
        durationMs = (System.nanoTime() - started) / 1_000_000,
    )
}
