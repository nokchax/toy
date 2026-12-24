package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.daysAgo
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.item.DeletedPayment
import com.nokchax.toy.common.ledger.item.LedgerItemService
import com.nokchax.toy.common.ledger.item.LedgerManualPaymentService
import com.nokchax.toy.common.ledger.item.LedgerPaymentDeletionService
import com.nokchax.toy.common.ledger.item.LedgerPaymentService
import com.nokchax.toy.common.ledger.item.NewItem
import com.nokchax.toy.common.ledger.item.PaymentItems
import com.nokchax.toy.common.ledger.query.LedgerQueryService
import com.nokchax.toy.common.ledger.query.TransactionView
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.Clock

@Component
class LedgerPaymentTools(
    private val queryService: LedgerQueryService,
    private val itemService: LedgerItemService,
    private val paymentService: LedgerPaymentService,
    private val manualPaymentService: LedgerManualPaymentService,
    private val deletionService: LedgerPaymentDeletionService,
    private val categoryService: LedgerCategoryService,
    private val ingestService: LedgerIngestService,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @McpTool(name = "ledger_transactions", description = "알림에서 만든 결제 목록 (시각, 금액, 통화, 가맹점, 결제수단, 할부, 취소 시각, 질문 상태, 답). 최근 것부터 최대 500개")
    fun transactions(
        @McpToolParam(description = "최근 며칠. 기본 30", required = false) days: Long?,
    ): List<TransactionView> = queryService.transactions(chatId, clock.daysAgo(days ?: DEFAULT_DAYS))

    @McpTool(
        name = "ledger_add_manual",
        description = "카드 알림이 오지 않은 지출(현금 등)을 직접 기록한다: 가게 · 총액 · 품목. 분류는 ledger_categories 의 이름. 시각은 지금. 만든 결제 · 품목을 돌려준다",
    )
    fun addManual(
        @McpToolParam(description = "가게 이름 (모르면 품목을 대표하는 짧은 말)") merchant: String,
        @McpToolParam(description = "총액 (원)") amount: BigDecimal,
        @McpToolParam(description = "품목 목록 (하나 이상)") items: List<ItemInput>,
    ): PaymentItems {
        if (amount.signum() <= 0) botError("금액은 0보다 커야 한다옹")
        val created = manualPaymentService.create(chatId, merchant, amount, newItems(items), clock.now())
        return itemService.paymentItems(chatId, created.transactionId)
    }

    @McpTool(
        name = "ledger_recategorize",
        description = "결제 하나의 분류를 바꾼다 (그 결제의 품목도 모두 같은 분류로). 사람이 바꿔 달라고 했을 때만 부른다. 바꾼 뒤 결제 · 품목을 돌려준다",
    )
    fun recategorize(
        @McpToolParam(description = "결제 id (ledger_transactions 의 id)") transactionId: Long,
        @McpToolParam(description = "ledger_categories 의 이름 하나 (예: \"생활용품 > 필기구\", \"보험\")") category: String,
    ): PaymentItems = paymentService.recategorize(chatId, transactionId, chosenCategory(category, categoryService.choices(chatId)))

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
    ): PaymentItems = itemService.revise(chatId, transactionId, newItems(items))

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

    private fun newItems(items: List<ItemInput>): List<NewItem> {
        if (items.isEmpty()) botError("품목이 하나는 있어야 한다옹")
        val choices = categoryService.choices(chatId)
        return items.map { it.toNewItem(chosenCategory(it.category, choices)) }
    }

    private fun chosenCategory(name: String, choices: List<Category>): Category {
        val category = Category.parse(name)
        if (category !in choices) botError("없는 분류다옹: $name (ledger_categories 에서 골라줘라옹)")
        return category
    }

    companion object {
        private const val DEFAULT_DAYS = 30L
    }
}

data class ItemInput(
    @field:McpToolParam(description = "품목 이름") val name: String,
    @field:McpToolParam(description = "수량. 없으면 1", required = false) val quantity: Int?,
    @field:McpToolParam(description = "이 품목에 쓴 금액 (수량만큼 합친 금액). 모르면 비운다", required = false) val amount: BigDecimal?,
    @field:McpToolParam(description = "ledger_categories 의 이름 하나 (예: \"생활용품 > 필기구\")") val category: String,
    @field:McpToolParam(description = "메모", required = false) val memo: String?,
) {
    fun toNewItem(category: Category) = NewItem(name, quantity ?: 1, amount, category, memo)
}
