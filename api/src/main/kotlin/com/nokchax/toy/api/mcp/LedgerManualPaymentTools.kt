package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.ledger.item.LedgerItemService
import com.nokchax.toy.common.ledger.item.LedgerManualPaymentService
import com.nokchax.toy.common.ledger.item.PaymentItems
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.Clock

@Component
class LedgerManualPaymentTools(
    private val manualPaymentService: LedgerManualPaymentService,
    private val itemService: LedgerItemService,
    private val inputReader: LedgerInputReader,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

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
        val created = manualPaymentService.create(chatId, merchant, amount, inputReader.items(items), clock.now())
        return itemService.paymentItems(chatId, created.transactionId)
    }
}
