package com.nokchax.toy.api

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.nokchax.toy.api.mcp.McpToolLogAspect
import com.nokchax.toy.common.domain.ledger.LedgerCategoryRepository
import com.nokchax.toy.common.ledger.category.resetTestCategories
import com.nokchax.toy.common.logging.RequestLogFilter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.ActiveProfiles
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension::class)
class ApiApplicationTest {

    @LocalServerPort
    private var port: Int = 0

    @Autowired
    private lateinit var categoryRepository: LedgerCategoryRepository

    private val client = HttpClient.newHttpClient()
    private val key = "test-key"

    private fun get(path: String, apiKey: String? = null): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI("http://localhost:$port$path")).GET()
        apiKey?.let { request.header("Authorization", "Bearer $it") }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun mcp(body: String, sessionId: String? = null): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI("http://localhost:$port/mcp"))
            .header("X-Api-Key", key)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString(body))
        sessionId?.let { request.header("Mcp-Session-Id", it) }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    @Test
    fun `health 는 키 없이 열린다`() {
        assertThat(get("/health").statusCode()).isEqualTo(200)
    }

    @Test
    fun `키가 없거나 틀리면 401`() {
        assertThat(get("/api/crawls").statusCode()).isEqualTo(401)
        val wrong = get("/api/crawls", apiKey = "wrong")
        assertThat(wrong.statusCode()).isEqualTo(401)
        assertThat(wrong.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json")
        assertThat(wrong.body()).isEqualTo("""{"error":"unauthorized"}""")
    }

    @Test
    fun `키가 맞으면 크롤 목록을 준다`() {
        val response = get("/api/crawls", apiKey = key)

        assertThat(response.statusCode()).isEqualTo(200)
        assertThat(response.body()).isEqualTo("[]")
    }

    @Test
    fun `없는 크롤은 400 과 이유를 준다`() {
        val response = get("/api/crawls/999", apiKey = key)

        assertThat(response.statusCode()).isEqualTo(400)
        assertThat(response.body()).contains("999번 크롤이 없다옹")
    }

    @Test
    fun `가계부 원문 · 결제 조회는 키가 있어야 한다`() {
        assertThat(get("/api/ledger/raw-messages").statusCode()).isEqualTo(401)
        assertThat(get("/api/ledger/raw-messages?status=FAILED", apiKey = key).statusCode()).isEqualTo(200)
        assertThat(get("/api/ledger/transactions?days=7", apiKey = key).body()).isEqualTo("[]")
        assertThat(get("/api/ledger/questions?status=ANSWERED", apiKey = key).body()).isEqualTo("[]")
    }

    @Test
    fun `결제 가게 · 결제수단 고치기는 PATCH 로, 없는 결제는 400 과 이유를 준다`() {
        val request = HttpRequest.newBuilder(URI("http://localhost:$port/api/ledger/transactions/999999"))
            .header("Authorization", "Bearer $key")
            .header("Content-Type", "application/json")
            .method("PATCH", HttpRequest.BodyPublishers.ofString("""{"merchant":"풍덕천주유소"}"""))
            .build()

        val response = client.send(request, HttpResponse.BodyHandlers.ofString())

        assertThat(response.statusCode()).isEqualTo(400)
        assertThat(response.body()).contains("없는 결제다옹: #999999")
    }

    @Test
    fun `없는 크롤의 값 추이는 400`() {
        assertThat(get("/api/crawls/999/values?days=30", apiKey = key).statusCode()).isEqualTo(400)
    }

    @Test
    fun `MCP 로 크롤 도구 목록을 받는다`() {
        val init = mcp(
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"test","version":"1"}}}""",
        )
        assertThat(init.statusCode()).isEqualTo(200)
        val sessionId = init.headers().firstValue("Mcp-Session-Id").orElseThrow()

        mcp("""{"jsonrpc":"2.0","method":"notifications/initialized"}""", sessionId)
        val tools = mcp("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""", sessionId)

        assertThat(tools.statusCode()).isEqualTo(200)
        assertThat(tools.body()).contains("list_crawls", "register_crawl", "run_crawl", "preview_crawl", "set_crawl_track_value", "crawl_values", "ledger_raw_messages", "ledger_transactions", "ledger_questions", "ledger_categories", "ledger_recategorize", "ledger_edit_payment", "ledger_update_items", "ledger_cancel_transaction", "ledger_restore_transaction", "ledger_delete_transaction", "ledger_restore_deleted", "ledger_add_raw_message", "ledger_withdrawals", "ledger_record_withdrawals", "ledger_stop_withdrawals", "ledger_answer_question", "ledger_add_manual", "ledger_reask", "reprocess_ledger", "app_logs", "calendar_list", "calendar_add", "calendar_update", "calendar_delete", "change_crawl_notify_mode", "delete_crawl", "ledger_skip_question", "ledger_never_ask", "ledger_add_category", "ledger_delete_category", "ledger_tags", "ledger_tag_report", "ledger_create_tag", "ledger_tag_transaction", "ledger_untag_transaction", "ledger_delete_tag", "habit_list", "habit_today", "habit_history", "habit_add", "habit_update", "habit_delete", "habit_check", "habit_pause", "habit_resume")
    }

    @Test
    fun `MCP 도구를 부르면 도구 이름 · 결과를 로그로 남긴다`(output: CapturedOutput) {
        categoryRepository.resetTestCategories(100L)
        val events = ListAppender<ILoggingEvent>().apply { start() }
        val loggers = listOf(McpToolLogAspect::class.java, RequestLogFilter::class.java).map { LoggerFactory.getLogger(it) as Logger }
        loggers.forEach { it.addAppender(events) }
        val init = mcp(
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"test","version":"1"}}}""",
        )
        val sessionId = init.headers().firstValue("Mcp-Session-Id").orElseThrow()
        mcp("""{"jsonrpc":"2.0","method":"notifications/initialized"}""", sessionId)

        val ok = mcp("""{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"ledger_categories","arguments":{}}}""", sessionId)
        val rejected = mcp("""{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"ledger_reask","arguments":{"transactionId":999}}}""", sessionId)

        assertThat(ok.body()).contains("식비")
        assertThat(rejected.body()).contains("없는 결제")
        loggers.forEach { it.detachAppender(events) }
        assertThat(output.out).contains("MCP 도구 성공", "MCP 도구 거절", "POST /mcp → 200 (")
        fun fields(event: ILoggingEvent) = event.keyValuePairs.orEmpty().associate { it.key to it.value }
        val success = events.list.single { it.formattedMessage == "MCP 도구 성공" }
        assertThat(success.mdcPropertyMap).containsEntry("tool", "ledger_categories")
        assertThat(fields(success)).containsKeys("elapsedTime", "mcpResult")
        val reject = events.list.single { it.formattedMessage == "MCP 도구 거절" }
        assertThat(reject.mdcPropertyMap).containsEntry("tool", "ledger_reask").containsEntry("transactionId", "999")
        assertThat(fields(reject)["mcpError"].toString()).contains("없는 결제")
        val requests = events.list.filter { it.loggerName == RequestLogFilter::class.java.name }.map { fields(it) }
        assertThat(requests).anySatisfy { assertThat(it).containsEntry("requestMethod", "POST").containsEntry("requestUri", "/mcp").containsEntry("responseStatus", 200).containsKey("requestBody") }
    }

    @Test
    fun `MCP 도 키가 없으면 401`() {
        val response = client.send(
            HttpRequest.newBuilder(URI("http://localhost:$port/mcp"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertThat(response.statusCode()).isEqualTo(401)
    }
}
