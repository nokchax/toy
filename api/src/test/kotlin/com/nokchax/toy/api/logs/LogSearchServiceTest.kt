package com.nokchax.toy.api.logs

import com.nokchax.toy.api.config.ApiProperties
import com.nokchax.toy.common.exception.BotException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException

class LogSearchServiceTest {
    private val requests = mutableListOf<Map<String, Any?>>()

    private fun hit(source: Map<String, Any?>) = SearchResponse.Hit(source)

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
                                "log" to mapOf("level" to "WARN", "logger" to "com.nokchax.toy.api.mcp.McpToolLogAspect"),
                                "service" to mapOf("name" to "toy-api"),
                                "process" to mapOf("pid" to 1),
                                "message" to "MCP 도구 ledger_reask 거절",
                                "transactionId" to "7",
                                "requestBody" to "가".repeat(600),
                                "error" to mapOf("stack_trace" to "e".repeat(2000)),
                            ),
                        ),
                        hit(mapOf("@timestamp" to "2026-11-30T06:20:50Z", "service" to mapOf("name" to "toy-bot"), "message" to "먼저")),
                    ),
                ),
            )
        }
    }

    private val service = LogSearchService(api, ApiProperties(logsUrl = "http://opensearch:9200"))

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
        assertThat(warn.app).isEqualTo("toy-api")
        assertThat(warn.level).isEqualTo("WARN")
        assertThat(warn.logger).isEqualTo("McpToolLogAspect")
        assertThat(warn.fields).containsEntry("transactionId", "7").doesNotContainKeys("process.pid", "log.level", "error.stack_trace")
        assertThat(warn.fields["requestBody"].toString()).startsWith("가".repeat(500)).contains("600자 중 앞부분")
        assertThat(warn.error).hasSizeLessThan(1600)

        val full = service.search(LogCondition(full = true)).entries.last()
        assertThat(full.fields["requestBody"]).isEqualTo("가".repeat(600))
        assertThat(full.error).hasSize(2000)
    }

    @Test
    fun `기간 · 줄 수는 한도 안으로, 잘못된 레벨과 주소 없음은 거절`() {
        service.search(LogCondition(minutes = 999_999, limit = 5000))
        assertThat(requests.last()["size"]).isEqualTo(200)
        assertThat(requests.last().toString()).contains("now-20160m")

        assertThatThrownBy { service.search(LogCondition(level = "LOUD")) }.isInstanceOf(BotException::class.java).hasMessageContaining("레벨은")
        assertThatThrownBy { LogSearchService(api, ApiProperties()).search(LogCondition()) }.hasMessageContaining("TOY_LOGS_OPENSEARCH_URL")
    }

    @Test
    fun `보낸 검색 본문 전체 - 빈 조건은 빼고, 앱 이름은 toy- 를 한 번만 붙인다`() {
        service.search(LogCondition(app = " TOY-Web ", level = " ", requestId = " r1 ", query = " 네이버페이 "))
        service.search(LogCondition(app = "", requestId = " ", query = " "))

        assertThat(requests.first()).isEqualTo(
            searchBody(
                size = 50,
                filters = listOf(since("60m"), mapOf("term" to mapOf("service.name" to "toy-web")), mapOf("term" to mapOf("requestId" to "r1"))),
                must = listOf(mapOf("query_string" to mapOf("query" to "네이버페이", "default_operator" to "AND", "lenient" to true))),
            ),
        )
        assertThat(requests.last()).isEqualTo(searchBody(size = 50, filters = listOf(since("60m")), must = emptyList()))
    }

    @Test
    fun `기간 · 줄 수는 1 아래로 내려가지 않는다`() {
        val result = service.search(LogCondition(minutes = 0, limit = 0))

        assertThat(result.minutes).isEqualTo(1)
        assertThat(requests.single()["size"]).isEqualTo(1)
    }

    @Test
    fun `시각을 못 읽으면 그대로, 스택이 없으면 오류 메시지를, 글자가 아닌 값은 자르지 않고 준다`() {
        val source = mapOf("@timestamp" to "어제", "error" to mapOf("message" to "고장"), "elapsedTime" to 12, "tags" to listOf("a"))

        val entry = serviceReturning(SearchResponse(SearchResponse.Hits(null, listOf(hit(source))))).search(LogCondition())

        assertThat(entry.total).isNull()
        assertThat(entry.entries.single()).isEqualTo(LogEntry("어제", null, null, null, null, mapOf("elapsedTime" to 12, "tags" to listOf("a")), "고장"))
    }

    @Test
    fun `저장소가 거절하거나 붙지 못하면 이유를 알린다`() {
        val refused = RestClientResponseException("bad", 400, "Bad Request", null, "x".repeat(400).toByteArray(), null)

        assertThatThrownBy { serviceFailing(refused).search(LogCondition()) }.isInstanceOf(BotException::class.java).hasMessage("로그 검색 실패 (400): ${"x".repeat(300)}")
        assertThatThrownBy { serviceFailing(RestClientException("끊김")).search(LogCondition()) }
            .isInstanceOf(BotException::class.java).hasMessage("로그 저장소(OpenSearch)에 붙지 못했다옹: 끊김")
    }

    private fun since(period: String) = mapOf("range" to mapOf("@timestamp" to mapOf("gte" to "now-$period")))

    private fun searchBody(size: Int, filters: List<Any>, must: List<Any>) = mapOf(
        "size" to size,
        "track_total_hits" to true,
        "sort" to listOf(mapOf("@timestamp" to "desc")),
        "query" to mapOf("bool" to mapOf("filter" to filters, "must" to must)),
    )

    private fun serviceReturning(response: SearchResponse) = serviceWith { response }

    private fun serviceFailing(failure: RestClientException) = serviceWith { throw failure }

    private fun serviceWith(respond: () -> SearchResponse): LogSearchService {
        val stub = object : OpenSearchApi {
            override fun search(index: String, body: Map<String, Any?>) = respond()
        }
        return LogSearchService(stub, ApiProperties(logsUrl = "http://opensearch:9200"))
    }
}
