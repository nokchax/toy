package com.nokchax.toy.common.logging

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class RequestLogFilterTest {
    @Test
    fun `키 · 쿠키 헤더와 로그인 쿼리 값은 가린다`() {
        val headers = RequestLogFilter.headers(listOf("X-Api-Key", "Authorization", "Cookie", "Content-Type")) { listOf("secret-value") }

        assertThat(headers).containsEntry("x-api-key", "***").containsEntry("authorization", "***").containsEntry("cookie", "***").containsEntry("content-type", "secret-value")
        assertThat(RequestLogFilter.maskQuery("code=abc&state=xyz&days=30&flag")).isEqualTo("code=***&state=***&days=30&flag")
        assertThat(RequestLogFilter.maskQuery(null)).isNull()
    }

    @Test
    fun `글 본문은 앞부분까지 남기고, HTML · 사진은 종류와 크기만, 빈 본문은 남기지 않는다`() {
        assertThat(RequestLogFilter.body("신한카드 승인 12,000원".toByteArray(), "text/plain;charset=UTF-8")).isEqualTo("신한카드 승인 12,000원")
        assertThat(RequestLogFilter.body("{\"a\":1}".toByteArray(), "application/json")).isEqualTo("{\"a\":1}")
        assertThat(RequestLogFilter.body(ByteArray(500), "image/jpeg")).isEqualTo("(image/jpeg 500 bytes)")
        assertThat(RequestLogFilter.body("<html></html>".toByteArray(), "text/html;charset=UTF-8")).isEqualTo("(text/html 13 bytes)")
        assertThat(RequestLogFilter.body(ByteArray(0), "application/json")).isNull()

        val long = RequestLogFilter.body("가".repeat(5000).toByteArray(), "application/json")!!
        assertThat(long).endsWith("…(총 15000 bytes 중 앞부분)").startsWith("가가가")
        assertThat(long.toByteArray().size).isLessThan(MAX_LOG_BODY_BYTES + 100)
    }
}
