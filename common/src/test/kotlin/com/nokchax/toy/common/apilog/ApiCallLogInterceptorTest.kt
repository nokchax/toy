package com.nokchax.toy.common.apilog

import com.nokchax.toy.common.domain.apilog.ApiCallLog
import com.nokchax.toy.common.domain.apilog.ApiCallStatus
import com.nokchax.toy.common.domain.apilog.ApiProvider
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.RestClient

class ApiCallLogInterceptorTest {
    private val recorded = mutableListOf<ApiCallLog>()
    private val builder = RestClient.builder().requestInterceptor(ApiCallLogInterceptor(ApiProvider.GOOGLE_CALENDAR, { "events.${it.method.name().lowercase()}" }, recorded::add))
    private val server = MockRestServiceServer.bindTo(builder).bufferContent().build()
    private val client = builder.build()

    @Test
    fun `요청 · 응답 본문을 남기고, 호출한 쪽도 응답을 그대로 읽는다`() {
        server.expect(requestTo("https://api.example.com/events")).andRespond(withSuccess("""{"id":"e1"}""", MediaType.APPLICATION_JSON))

        val body = client.post().uri("https://api.example.com/events").contentType(MediaType.APPLICATION_JSON).body("""{"summary":"치과"}""").retrieve().body(String::class.java)

        assertThat(body).isEqualTo("""{"id":"e1"}""")
        val entry = recorded.single()
        assertThat(entry).extracting("provider", "operation", "status", "httpStatus", "requestBody", "responseBody", "error")
            .containsExactly(ApiProvider.GOOGLE_CALENDAR, "events.post", ApiCallStatus.SUCCESS, 200, """{"summary":"치과"}""", """{"id":"e1"}""", null)
    }

    @Test
    fun `오류 응답도 상태와 본문을 남긴다`() {
        server.expect(requestTo("https://api.example.com/events/x")).andRespond(withStatus(HttpStatus.NOT_FOUND).body("""{"error":"notFound"}"""))

        assertThatThrownBy { client.get().uri("https://api.example.com/events/x").retrieve().body(String::class.java) }.isInstanceOf(HttpClientErrorException.NotFound::class.java)

        assertThat(recorded.single()).extracting("status", "httpStatus", "responseBody", "error")
            .containsExactly(ApiCallStatus.FAILED, 404, """{"error":"notFound"}""", "HTTP 404")
    }
}
