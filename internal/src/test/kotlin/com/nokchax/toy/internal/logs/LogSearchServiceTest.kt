package com.nokchax.toy.internal.logs

import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.internal.config.InternalProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class LogSearchServiceTest {
    private val requests = mutableListOf<Map<String, Any?>>()

    private fun hit(source: Map<String, Any?>) = SearchResponse.Hit(source)

    /** 최근 것부터 온다 (sort desc) */
    private val api = object : OpenSearchApi {
        override fun search(index: String, body: Map<String, Any?>): SearchResponse {
            requests.add(body)
            return SearchResponse(
                SearchResponse.Hits(
                    SearchResponse.Total(2),
                    listOf(
                        hit(
                            mapOf(
                                "@timestamp" to "2026-11-30T06:20:52.245388646Z",
                                "log" to mapOf("level" to "WARN", "logger" to "com.nokchax.toy.internal.mcp.McpToolLogAspect"),
                                "service" to mapOf("name" to "toy-internal"),
                                "process" to mapOf("pid" to 1),
                                "message" to "MCP 도구 ledger_reask 거절",
                                "transactionId" to "7",
                                "http" to mapOf("request" to mapOf("body" to mapOf("content" to "가".repeat(600)))),
                                "error" to mapOf("stack_trace" to "e".repeat(2000)),
                            ),
                        ),
                        hit(mapOf("@timestamp" to "2026-11-30T06:20:50Z", "service" to mapOf("name" to "toy-bot"), "message" to "먼저")),
                    ),
                ),
            )
        }
    }

    private val service = LogSearchService(api, InternalProperties(logsUrl = "http://opensearch:9200"))

    @Test
    fun `조건을 OpenSearch 검색으로 바꾸고, 결과는 시간 순 · 한국 시간 · 점으로 펼친 필드 · 긴 글은 앞부분만`() {
        val result = service.search(LogCondition(app = "bot", level = "warn", transactionId = 7, query = "네이버페이", minutes = 30, limit = 10))

        val filter = ((requests.single()["query"] as Map<*, *>)["bool"] as Map<*, *>)["filter"] as List<*>
        assertThat(filter).contains(
            mapOf("range" to mapOf("@timestamp" to mapOf("gte" to "now-30m"))),
            mapOf("term" to mapOf("service.name" to "toy-bot")),
            mapOf("terms" to mapOf("log.level" to listOf("WARN", "ERROR"))),
            mapOf("term" to mapOf("transactionId" to "7")),
        )
        assertThat(requests.single()["size"]).isEqualTo(10)

        assertThat(result.total).isEqualTo(2)
        assertThat(result.entries.map { it.message }).containsExactly("먼저", "MCP 도구 ledger_reask 거절")
        val warn = result.entries.last()
        assertThat(warn.time).isEqualTo("2026-11-30 15:20:52.245")
        assertThat(warn.app).isEqualTo("toy-internal")
        assertThat(warn.level).isEqualTo("WARN")
        assertThat(warn.logger).isEqualTo("McpToolLogAspect")
        assertThat(warn.fields).containsEntry("transactionId", "7").doesNotContainKeys("process.pid", "log.level", "error.stack_trace")
        assertThat(warn.fields["http.request.body.content"].toString()).startsWith("가".repeat(500)).contains("600자 중 앞부분")
        assertThat(warn.error).hasSizeLessThan(1600)

        val full = service.search(LogCondition(full = true)).entries.last()
        assertThat(full.fields["http.request.body.content"]).isEqualTo("가".repeat(600))
        assertThat(full.error).hasSize(2000)
    }

    @Test
    fun `기간 · 줄 수는 한도 안으로, 잘못된 레벨과 주소 없음은 거절`() {
        service.search(LogCondition(minutes = 999_999, limit = 5000))
        assertThat(requests.last()["size"]).isEqualTo(200)
        assertThat(requests.last().toString()).contains("now-20160m")

        assertThatThrownBy { service.search(LogCondition(level = "LOUD")) }.isInstanceOf(BotException::class.java).hasMessageContaining("레벨은")
        assertThatThrownBy { LogSearchService(api, InternalProperties()).search(LogCondition()) }.hasMessageContaining("TOY_LOGS_OPENSEARCH_URL")
    }
}
