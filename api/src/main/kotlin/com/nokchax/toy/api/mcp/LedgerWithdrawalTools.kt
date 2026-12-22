package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.ledger.withdrawal.LedgerWithdrawalService
import com.nokchax.toy.common.ledger.withdrawal.WithdrawalTarget
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component

@Component
class LedgerWithdrawalTools(
    private val withdrawalService: LedgerWithdrawalService,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @McpTool(name = "ledger_withdrawals", description = "은행 출금 알림을 결제로 넣는 상대 목록 (알림의 받는 쪽, 가계부에 보일 이름, 분류). 여기 없는 상대의 출금은 원문만 남는다")
    fun withdrawals(): List<WithdrawalTarget> = withdrawalService.list(chatId)

    @McpTool(
        name = "ledger_record_withdrawals",
        description = "이 상대로 나가는 은행 출금 알림을 결제로 넣게 한다 (전세대출 이자, 월세 등). 정한 이름 · 분류로 묻지 않고 넣는다. " +
            "이미 받은 출금 알림은 reprocess_ledger 로 다시 처리하면 결제가 된다 (같은 출금을 직접 적어 둔 결제가 있으면 먼저 지운다). 사람이 부탁했을 때만 부른다",
    )
    fun recordWithdrawals(
        @McpToolParam(description = "출금 알림에 찍힌 받는 쪽 그대로 (사람 이름 또는 계좌번호. ledger_raw_messages 의 출금 원문에서 \"금액원\" 뒤)") counterparty: String,
        @McpToolParam(description = "ledger_categories 의 이름 하나 (예: \"주거/통신 > 월세\")") category: String,
        @McpToolParam(description = "가계부에 보일 이름 (예: \"월세\"). 없으면 받는 쪽 그대로", required = false) name: String?,
    ): WithdrawalTarget = withdrawalService.add(chatId, counterparty, name, category)

    @McpTool(name = "ledger_stop_withdrawals", description = "이 상대의 출금을 더는 결제로 넣지 않는다 (이미 넣은 결제는 그대로). 사람이 부탁했을 때만 부른다")
    fun stopWithdrawals(
        @McpToolParam(description = "ledger_withdrawals 의 counterparty") counterparty: String,
    ): WithdrawalTarget = withdrawalService.remove(chatId, counterparty)
}
