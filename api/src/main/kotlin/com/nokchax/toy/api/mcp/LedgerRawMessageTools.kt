package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.ingest.ReprocessResult
import com.nokchax.toy.common.ledger.query.LedgerQueryService
import com.nokchax.toy.common.ledger.query.RawMessageView
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component

@Component
class LedgerRawMessageTools(
    private val queryService: LedgerQueryService,
    private val ingestService: LedgerIngestService,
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

    @McpTool(
        name = "ledger_add_raw_message",
        description = "폰이 보내지 못한 알림(캡처 등)을 원문으로 옮겨 넣는다. 폰 알림과 똑같이 처리한다: 결제 알림이면 결제 · 질문이 생기고, " +
            "입출금 알림처럼 결제가 아니면 IGNORED 로 원문만 남는다. 저장한 원문을 돌려준다. 사람이 부탁했을 때만 부른다",
    )
    fun addRawMessage(
        @McpToolParam(description = "알림 내용 그대로 (제목 · 본문, 줄바꿈 포함)") body: String,
        @McpToolParam(description = "알림을 보낸 앱 (예: 신한 SOL). 없으면 비운다", required = false) sender: String?,
        @McpToolParam(description = "받은 시각 \"yyyy-MM-dd HH:mm\" 또는 \"MM-dd HH:mm\" (한국 시간). 없으면 지금", required = false) receivedAt: String?,
    ): RawMessageView = ingestService.addRawMessage(chatId, sender, body, receivedAt)

    @McpTool(
        name = "reprocess_ledger",
        description = "결제로 만들지 못한 원문(PENDING · FAILED · IGNORED)을 지금 템플릿 · 필터로 다시 처리한다. 템플릿을 넣거나 고친 뒤 부른다. " +
            "여전히 맞는 템플릿이 없는 결제 알림은 PENDING 이 되고 bot 이 새 형식 초안을 다시 묻는다",
    )
    fun reprocess(): ReprocessResult = ingestService.reprocess(chatId)
}
