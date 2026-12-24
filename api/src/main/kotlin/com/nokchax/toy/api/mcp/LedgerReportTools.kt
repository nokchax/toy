package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.function.thisMonth
import com.nokchax.toy.common.function.toYearMonth
import com.nokchax.toy.common.function.today
import com.nokchax.toy.common.ledger.summary.LedgerSummaryService
import com.nokchax.toy.common.ledger.summary.MonthReport
import com.nokchax.toy.common.ledger.summary.Overview
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class LedgerReportTools(
    private val summaryService: LedgerSummaryService,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @McpTool(
        name = "ledger_summary",
        description = "소비 요약 (원화, 취소 제외): 오늘 · 이번 주(월요일부터) · 이번 달 합계, 지난달 같은 기간 합계, 이번 달 대분류별 금액 · 비율과 소분류",
    )
    fun summary(): Overview = summaryService.overview(chatId, clock.now())

    @McpTool(name = "ledger_month_report", description = "한 달 결산: 합계 · 건수 · 하루 평균, 지난달 합계, 분류별 금액 · 비율, 많이 쓴 가맹점 5곳")
    fun monthReport(
        @McpToolParam(description = "yyyy-MM (예: 2026-11). 없으면 이번 달", required = false) month: String?,
    ): MonthReport {
        val reportMonth = month?.toYearMonth() ?: clock.thisMonth()
        return summaryService.monthReport(chatId, reportMonth, clock.today())
    }
}
