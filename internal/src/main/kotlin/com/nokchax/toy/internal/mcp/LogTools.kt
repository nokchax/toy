package com.nokchax.toy.internal.mcp

import com.nokchax.toy.internal.logs.LogCondition
import com.nokchax.toy.internal.logs.LogSearchResult
import com.nokchax.toy.internal.logs.LogSearchService
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component

/** 앱 로그 검색 MCP 도구. 디버깅할 때 DB 상태만 보고 추측하지 않고 실제로 무슨 일이 있었는지 본다 */
@Component
class LogTools(
    private val logSearchService: LogSearchService,
) {
    @McpTool(
        name = "app_logs",
        description = "toy 앱(bot · crawler · internal · external) 로그 검색 (OpenSearch, 14일 보관). 오래된 것부터 돌려준다. " +
            "한 결제의 흐름은 transactionId, 웹 요청 하나는 requestId 로 거른다. " +
            "fields 에 MDC(job · runId · chatId · questionId · crawlId · tool …), 웹 요청/응답(http.request.body.content 등), " +
            "텔레그램 주고받은 글(telegram.text), MCP 결과(mcp.result), Claude 호출 요약(apiCallLogId)이 있다",
    )
    fun appLogs(
        @McpToolParam(description = "앱: bot / crawler / internal / external. 없으면 전체", required = false) app: String?,
        @McpToolParam(description = "이 레벨 이상: DEBUG / INFO / WARN / ERROR. 없으면 전체", required = false) level: String?,
        @McpToolParam(description = "결제 id (앱이 달라도 그 결제의 로그를 모두)", required = false) transactionId: Long?,
        @McpToolParam(description = "웹 요청 id (internal · external 요청 하나의 로그)", required = false) requestId: String?,
        @McpToolParam(
            description = "검색어 (Lucene query_string, 여러 개는 AND). 예: 네이버페이, message:텔레그램, tool:ledger_reask, http.response.status_code:[400 TO 599]",
            required = false,
        ) query: String?,
        @McpToolParam(description = "최근 몇 분. 기본 60, 최대 14일(20160)", required = false) minutes: Long?,
        @McpToolParam(description = "최대 줄 수. 기본 50, 최대 200 (최근 것부터 골라 시간 순으로)", required = false) limit: Int?,
        @McpToolParam(description = "true 면 본문 · 스택을 자르지 않는다. 기본 false (글 500자 · 스택 1500자)", required = false) full: Boolean?,
    ): LogSearchResult = logSearchService.search(LogCondition(app, level, transactionId, requestId, query, minutes, limit, full))
}
