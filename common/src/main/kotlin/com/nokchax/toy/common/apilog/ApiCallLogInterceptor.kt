package com.nokchax.toy.common.apilog

import com.nokchax.toy.common.domain.apilog.ApiCallLog
import com.nokchax.toy.common.domain.apilog.ApiProvider
import com.nokchax.toy.common.logging.elapsedMs
import org.springframework.http.HttpRequest
import org.springframework.http.client.ClientHttpRequestExecution
import org.springframework.http.client.ClientHttpRequestInterceptor
import org.springframework.http.client.ClientHttpResponse
import java.io.IOException

/**
 * 응답 본문을 읽고 나서도 호출한 쪽이 다시 읽어야 하므로 BufferingClientHttpRequestFactory 와 함께 쓴다.
 */
class ApiCallLogInterceptor(
    private val provider: ApiProvider,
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
        httpStatus = status,
        requestBody = requestBody,
        responseBody = responseBody?.ifEmpty { null },
        error = error,
        durationMs = elapsedMs(started),
    )
}
