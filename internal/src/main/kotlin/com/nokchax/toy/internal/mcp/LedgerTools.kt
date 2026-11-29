package com.nokchax.toy.internal.mcp

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.ledger.LedgerIngestService
import com.nokchax.toy.common.ledger.LedgerQueryService
import com.nokchax.toy.common.ledger.LedgerQuestionService
import com.nokchax.toy.common.ledger.LedgerSummaryService
import com.nokchax.toy.common.ledger.MonthReport
import com.nokchax.toy.common.ledger.Overview
import com.nokchax.toy.common.ledger.QuestionView
import com.nokchax.toy.common.ledger.RawMessageView
import com.nokchax.toy.common.ledger.ReprocessResult
import com.nokchax.toy.common.ledger.TransactionView
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.YearMonth
import java.time.ZonedDateTime

/** 가계부 MCP 도구: 받은 알림 원문 · 결제 조회, 파서를 고친 뒤 다시 처리 */
@Component
class LedgerTools(
    private val queryService: LedgerQueryService,
    private val ingestService: LedgerIngestService,
    private val questionService: LedgerQuestionService,
    private val summaryService: LedgerSummaryService,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @McpTool(
        name = "ledger_raw_messages",
        description = "폰에서 받은 결제 알림 원문 최근 100개 (보낸 앱, 원문, 처리 상태, 실패 · 무시 사유). 파서가 못 읽은 형식을 찾을 때 FAILED 로 본다",
    )
    fun rawMessages(
        @McpToolParam(description = "PENDING(처리 전) / PARSED(결제로 만듦) / IGNORED(결제 아님) / FAILED(못 읽음). 없으면 전체", required = false) status: LedgerParseStatus?,
    ): List<RawMessageView> = queryService.rawMessages(chatId, status)

    @McpTool(name = "ledger_transactions", description = "알림에서 만든 결제 목록 (시각, 금액, 통화, 가맹점, 결제수단, 할부, 취소 시각, 질문 상태, 답). 최근 것부터 최대 500개")
    fun transactions(
        @McpToolParam(description = "최근 며칠. 기본 30", required = false) days: Long?,
    ): List<TransactionView> = queryService.transactions(chatId, ZonedDateTime.now(clock).minusDays(days ?: 30))

    @McpTool(
        name = "ledger_questions",
        description = "봇이 결제마다 보낸 '무엇을 샀는지' 질문과 받은 답. 최근 100개 (가맹점, 금액, 결제 시각, 상태, 답 원문)",
    )
    fun questions(
        @McpToolParam(description = "WAITING(보내기 전) / ASKED(답 기다림) / ANSWERED / SKIPPED / CANCELED. 없으면 전체", required = false) status: LedgerQuestionStatus?,
    ): List<QuestionView> = questionService.questions(chatId, status)

    @McpTool(
        name = "ledger_summary",
        description = "소비 요약 (원화, 취소 제외): 오늘 · 이번 주(월요일부터) · 이번 달 합계, 지난달 같은 기간 합계, 이번 달 대분류별 금액 · 비율과 소분류",
    )
    fun summary(): Overview = summaryService.overview(chatId)

    @McpTool(name = "ledger_month_report", description = "한 달 결산: 합계 · 건수 · 하루 평균, 지난달 합계, 분류별 금액 · 비율, 많이 쓴 가맹점 5곳")
    fun monthReport(
        @McpToolParam(description = "yyyy-MM (예: 2026-11). 없으면 이번 달", required = false) month: String?,
    ): MonthReport = summaryService.monthReport(chatId, month?.let { YearMonth.parse(it) } ?: YearMonth.now(clock))

    @McpTool(name = "reprocess_ledger", description = "결제로 만들지 못한 원문(PENDING · FAILED · IGNORED)을 지금 파서로 다시 처리한다. 파서를 고쳐 배포한 뒤 부른다")
    fun reprocess(): ReprocessResult = ingestService.reprocess(chatId)
}
