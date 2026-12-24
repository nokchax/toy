package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.item.DeletedPayment
import com.nokchax.toy.common.ledger.item.LedgerItemService
import com.nokchax.toy.common.ledger.item.LedgerPaymentDeletionService
import com.nokchax.toy.common.ledger.item.PaymentItems
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component

@Component
class LedgerPaymentDeletionTools(
    private val deletionService: LedgerPaymentDeletionService,
    private val ingestService: LedgerIngestService,
    private val itemService: LedgerItemService,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @McpTool(
        name = "ledger_delete_transaction",
        description = "결제가 아닌 알림이 결제로 들어왔을 때 아예 지운다 (결제 · 품목 · 질문 · 주문 연결). 목록 · 합계 어디에도 안 남는다. " +
            "알림 원문은 DISMISSED 로 남아 다시 처리되지 않고, ledger_restore_deleted 로 되돌린다 (직접 적은 결제는 못 되돌림). " +
            "카드사가 취소한 결제는 지우지 말고 그대로 둔다. 사람이 지워 달라고 했을 때만 부른다",
    )
    fun deleteTransaction(
        @McpToolParam(description = "결제 id (ledger_transactions 의 id)") transactionId: Long,
    ): DeletedPayment = deletionService.delete(chatId, transactionId)

    @McpTool(name = "ledger_restore_deleted", description = "ledger_delete_transaction 으로 지운 결제를 알림 원문을 다시 처리해 되살린다 (새 결제 id, 질문도 다시 나간다)")
    fun restoreDeleted(
        @McpToolParam(description = "지운 결제의 알림 원문 id (ledger_raw_messages 의 id, 상태 DISMISSED)") rawMessageId: Long,
    ): PaymentItems {
        val transactionId = ingestService.restoreDismissed(chatId, rawMessageId)
            ?: botError("원문을 다시 처리했지만 결제가 되지 않았다옹 (지금 파서로는 결제가 아님)")
        return itemService.paymentItems(chatId, transactionId)
    }
}
