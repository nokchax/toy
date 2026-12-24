package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.function.daysAgo
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.ledger.item.LedgerItemService
import com.nokchax.toy.common.ledger.item.LedgerPaymentService
import com.nokchax.toy.common.ledger.item.PaymentItems
import com.nokchax.toy.common.ledger.query.LedgerQueryService
import com.nokchax.toy.common.ledger.query.TransactionView
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class LedgerPaymentTools(
    private val queryService: LedgerQueryService,
    private val itemService: LedgerItemService,
    private val paymentService: LedgerPaymentService,
    private val inputReader: LedgerInputReader,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @McpTool(name = "ledger_transactions", description = "알림에서 만든 결제 목록 (시각, 금액, 통화, 가맹점, 결제수단, 할부, 취소 시각, 질문 상태, 답). 최근 것부터 최대 500개")
    fun transactions(
        @McpToolParam(description = "최근 며칠. 기본 30", required = false) days: Long?,
    ): List<TransactionView> = queryService.transactions(chatId, clock.daysAgo(days ?: DEFAULT_DAYS))

    @McpTool(
        name = "ledger_recategorize",
        description = "결제 하나의 분류를 바꾼다 (그 결제의 품목도 모두 같은 분류로). 사람이 바꿔 달라고 했을 때만 부른다. 바꾼 뒤 결제 · 품목을 돌려준다",
    )
    fun recategorize(
        @McpToolParam(description = "결제 id (ledger_transactions 의 id)") transactionId: Long,
        @McpToolParam(description = "ledger_categories 의 이름 하나 (예: \"생활용품 > 필기구\", \"보험\")") category: String,
    ): PaymentItems = paymentService.recategorize(chatId, transactionId, inputReader.category(category))

    @McpTool(
        name = "ledger_edit_payment",
        description = "결제 하나의 가게(사용처) · 결제수단을 고친다. 넘긴 것만 바꾼다. 가게는 그 이름의 가게로 옮기고 (없으면 새로), 분류가 없는 결제면 그 가게가 기억한 분류가 들어간다. " +
            "무엇을 샀는지(품목 · 용도)는 여기가 아니라 ledger_update_items 로 고친다. 사람이 바꿔 달라고 했을 때만 부른다. 바꾼 뒤 결제 · 품목을 돌려준다",
    )
    fun editPayment(
        @McpToolParam(description = "결제 id (ledger_transactions 의 id)") transactionId: Long,
        @McpToolParam(description = "새 가게 이름 (예: \"풍덕천주유소\"). 안 바꾸면 비운다", required = false) merchant: String?,
        @McpToolParam(description = "새 결제수단 (예: \"현금\", \"신한카드(1234)\", 32자까지). 안 바꾸면 비우고, \"\" 를 주면 지운다", required = false) paymentMethod: String?,
    ): PaymentItems = paymentService.editPayment(chatId, transactionId, merchant, paymentMethod)

    @McpTool(
        name = "ledger_update_items",
        description = "결제 하나의 품목을 통째로 바꾼다 (이름 · 수량 · 금액 · 분류 · 메모). 이름 · 개당 금액 · 분류 · 메모가 같은 품목은 한 줄로 합쳐진다. " +
            "대표 분류는 금액이 가장 큰 품목의 분류. 사람이 고쳐 달라고 했을 때만 부른다. 바꾼 뒤 결제 · 품목을 돌려준다",
    )
    fun updateItems(
        @McpToolParam(description = "결제 id (ledger_transactions 의 id)") transactionId: Long,
        @McpToolParam(description = "새 품목 목록 (하나 이상). 지금 품목은 모두 지워지고 이 목록으로 바뀐다") items: List<ItemInput>,
    ): PaymentItems = itemService.revise(chatId, transactionId, inputReader.items(items))

    @McpTool(
        name = "ledger_cancel_transaction",
        description = "결제를 취소로 표시한다 (목록에는 취소로 남고 합계에서 빠진다. 답하지 않은 질문은 닫힌다). 카드 취소 문자가 안 왔을 때 등. 결제가 아닌 알림이면 ledger_delete_transaction. ledger_restore_transaction 으로 되돌린다",
    )
    fun cancelTransaction(
        @McpToolParam(description = "결제 id (ledger_transactions 의 id)") transactionId: Long,
    ): PaymentItems = paymentService.cancel(chatId, transactionId, clock.now())

    @McpTool(name = "ledger_restore_transaction", description = "ledger_cancel_transaction 으로 잘못 취소한 결제를 되살린다. 닫힌 질문은 그대로라 필요하면 ledger_reask 를 부른다")
    fun restoreTransaction(
        @McpToolParam(description = "결제 id (ledger_transactions 의 id)") transactionId: Long,
    ): PaymentItems = paymentService.restore(chatId, transactionId)

    companion object {
        private const val DEFAULT_DAYS = 30L
    }
}
