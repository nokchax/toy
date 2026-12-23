package com.nokchax.toy.common.logging

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import jakarta.servlet.http.HttpServletResponse
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse

class RequestLogFilterTest {
    private val logger = LoggerFactory.getLogger(RequestLogFilter::class.java) as Logger
    private val appender = ListAppender<ILoggingEvent>().apply { start() }

    @BeforeEach
    fun captureLogs() = logger.addAppender(appender)

    @AfterEach
    fun stopCapturing() {
        logger.detachAppender(appender)
    }

    private fun loggedFields() = appender.list.single().keyValuePairs.associate { it.key to it.value }

    @Test
    fun `요청 하나에 한 줄, 메시지는 요약이고 값은 camelCase 필드로 남긴다`() {
        val request = MockHttpServletRequest("POST", "/mcp").apply {
            queryString = "days=30&key=secret"
            remoteAddr = "127.0.0.1"
            addHeader("Authorization", "Bearer secret")
            contentType = "application/json"
            setContent("{\"a\":1}".toByteArray())
        }
        val response = MockHttpServletResponse()
        RequestLogFilter(skip = { false }).doFilter(request, response) { req, res ->
            req.inputStream.readAllBytes()
            (res as HttpServletResponse).status = 201
            res.contentType = "application/json"
            res.writer.write("{\"ok\":true}")
        }

        val fields = loggedFields()
        assertThat(appender.list.single().formattedMessage).matches("POST /mcp → 201 \\(\\d+ms\\)")
        assertThat(fields).containsEntry("requestMethod", "POST").containsEntry("requestUri", "/mcp")
            .containsEntry("requestParam", "days=30&key=***").containsEntry("requestIp", "127.0.0.1")
            .containsEntry("requestBody", "{\"a\":1}").containsEntry("responseStatus", 201).containsEntry("responseBody", "{\"ok\":true}")
            .containsKey("elapsedTime")
        assertThat(fields["requestHeader"] as String).contains("\"authorization\":\"***\"").doesNotContain("secret")
        assertThat(response.contentAsString).isEqualTo("{\"ok\":true}")
    }

    @Test
    fun `처리하다 예외가 나도 로그를 남기고, 써 둔 응답을 내보낸 뒤 예외를 그대로 던진다`() {
        val response = MockHttpServletResponse()

        assertThatThrownBy {
            RequestLogFilter(skip = { false }).doFilter(MockHttpServletRequest("GET", "/x"), response) { _, res ->
                res.contentType = "text/plain"
                res.writer.write("partial")
                error("boom")
            }
        }.hasMessage("boom")

        assertThat(loggedFields()).containsEntry("responseBody", "partial").doesNotContainKeys("requestParam", "requestBody")
        assertThat(response.contentAsString).isEqualTo("partial")
    }

    @Test
    fun `흘려보내는 응답은 잡아 두지 않고 본문도 남기지 않는다`() {
        val response = MockHttpServletResponse()

        RequestLogFilter(skip = { false }, streaming = { true }).doFilter(MockHttpServletRequest("GET", "/sse"), response) { _, res ->
            res.writer.write("event")
            assertThat(response.contentAsString).isEqualTo("event")
        }

        assertThat(loggedFields()).containsEntry("responseStatus", 200).doesNotContainKey("responseBody")
    }

    @Test
    fun `키 · 쿠키 헤더와 로그인 쿼리 값은 가린다`() {
        val headers = RequestLogFields.headers(listOf("X-Api-Key", "Authorization", "Cookie", "Content-Type")) { listOf("secret-value") }

        assertThat(headers).containsEntry("x-api-key", "***").containsEntry("authorization", "***").containsEntry("cookie", "***").containsEntry("content-type", "secret-value")
        assertThat(RequestLogFields.maskQuery("code=abc&state=xyz&days=30&flag")).isEqualTo("code=***&state=***&days=30&flag")
        assertThat(RequestLogFields.maskQuery(null)).isNull()
    }

    @Test
    fun `헤더는 JSON 글 하나로 합치고, IP 는 프록시가 넘긴 첫 주소를 쓴다`() {
        val json = RequestLogFields.jsonObject(linkedMapOf("content-type" to "application/json", "user-agent" to "a \"b\"\\c\nd"))

        assertThat(json).isEqualTo("{\"content-type\":\"application/json\",\"user-agent\":\"a \\\"b\\\"\\\\c\\nd\"}")
        assertThat(RequestLogFields.jsonObject(emptyMap())).isNull()
        assertThat(RequestLogFields.clientIp("203.0.113.7, 10.0.0.1", "127.0.0.1")).isEqualTo("203.0.113.7")
        assertThat(RequestLogFields.clientIp(null, "127.0.0.1")).isEqualTo("127.0.0.1")
    }

    @Test
    fun `글 본문은 앞부분까지 남기고, HTML · 사진은 종류와 크기만, 빈 본문은 남기지 않는다`() {
        assertThat(RequestLogFields.body("신한카드 승인 12,000원".toByteArray(), "text/plain;charset=UTF-8")).isEqualTo("신한카드 승인 12,000원")
        assertThat(RequestLogFields.body("{\"a\":1}".toByteArray(), "application/json")).isEqualTo("{\"a\":1}")
        assertThat(RequestLogFields.body(ByteArray(500), "image/jpeg")).isEqualTo("(image/jpeg 500 bytes)")
        assertThat(RequestLogFields.body("<html></html>".toByteArray(), "text/html;charset=UTF-8")).isEqualTo("(text/html 13 bytes)")
        assertThat(RequestLogFields.body(ByteArray(0), "application/json")).isNull()

        val long = RequestLogFields.body("가".repeat(5000).toByteArray(), "application/json")!!
        assertThat(long).endsWith("…(총 15000 bytes 중 앞부분)").startsWith("가가가")
        assertThat(long.toByteArray().size).isLessThan(MAX_LOG_BODY_BYTES + 100)
    }
}
