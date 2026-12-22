package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.function.toIsoDate
import com.nokchax.toy.common.ledger.tag.LedgerTagService
import com.nokchax.toy.common.ledger.tag.TagReport
import com.nokchax.toy.common.ledger.tag.TagSummary
import com.nokchax.toy.common.ledger.tag.TagView
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component

@Component
class LedgerTagTools(
    private val tagService: LedgerTagService,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @McpTool(name = "ledger_tags", description = "태그 목록 (여행처럼 분류와 상관없이 결제를 묶은 것). 이름 · 자동으로 붙일 기간 · 취소 뺀 원화 합계")
    fun tags(): List<TagSummary> = tagService.list(chatId)

    @McpTool(
        name = "ledger_tag_report",
        description = "태그 하나의 합계 · 분류별 · 날짜별 금액과 붙은 결제 전부(취소 포함, 시간순, 분류 포함). \"공주여행에서 밥값 얼마\" 처럼 물으면 payments 를 분류로 걸러 답한다",
    )
    fun tagReport(
        @McpToolParam(description = "태그 이름 (예: 공주여행)") name: String,
    ): TagReport = tagService.report(chatId, name)

    @McpTool(
        name = "ledger_create_tag",
        description = "태그를 만든다 (있으면 그대로). 기간을 주면 그 기간(결제일 기준, 한국 시간)의 결제에 붙이고, 앞으로 그 기간에 들어오는 결제(알림 · 직접 기록)에도 자동으로 붙는다. " +
            "이름에 띄어쓰기는 못 쓴다",
    )
    fun createTag(
        @McpToolParam(description = "태그 이름 (예: 공주여행)") name: String,
        @McpToolParam(description = "기간 시작일 yyyy-MM-dd. 없으면 기간 없이 만든다 (직접 붙인 결제만)", required = false) startsOn: String?,
        @McpToolParam(description = "기간 마지막 날 yyyy-MM-dd (포함). 없으면 시작일 하루", required = false) endsOn: String?,
    ): TagView = tagService.create(chatId, name, startsOn?.toIsoDate(), endsOn?.toIsoDate())

    @McpTool(name = "ledger_tag_transaction", description = "결제 하나에 태그를 붙인다. 없는 태그면 기간 없이 만든다")
    fun tagTransaction(
        @McpToolParam(description = "결제 id (ledger_transactions 의 id)") transactionId: Long,
        @McpToolParam(description = "태그 이름") name: String,
    ): TagView = tagService.attach(chatId, transactionId, name)

    @McpTool(name = "ledger_untag_transaction", description = "결제 하나에서 태그를 뗀다 (기간 안의 결제여도 다시 붙지 않는다). 여행과 상관없는 구독료 같은 것")
    fun untagTransaction(
        @McpToolParam(description = "결제 id") transactionId: Long,
        @McpToolParam(description = "태그 이름") name: String,
    ): TagView = tagService.detach(chatId, transactionId, name)

    @McpTool(name = "ledger_delete_tag", description = "태그를 지운다. 결제는 그대로 두고 태그만 떨어진다. 떨어진 결제 수를 돌려준다")
    fun deleteTag(
        @McpToolParam(description = "태그 이름") name: String,
    ): Int = tagService.delete(chatId, name)
}
