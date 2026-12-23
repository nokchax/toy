package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandHandler
import com.nokchax.toy.bot.command.SubCommand
import com.nokchax.toy.bot.command.SubCommandsOf
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.ledger.withdrawal.LedgerWithdrawalService
import org.springframework.stereotype.Component

@Component
@SubCommandsOf("ledger")
class LedgerWithdrawalHandler(
    private val withdrawalService: LedgerWithdrawalService,
) : CommandHandler {

    @SubCommand("wd", aliases = ["withdraw"], usage = WD_USAGE, description = "출금 알림을 결제로 넣을 상대 (전세대출 이자 · 월세 등)")
    fun withdrawals(request: BotRequest): TextResponse = when (request.arg(0)?.lowercase()) {
        null -> TextResponse(LedgerListFormats.withdrawals(withdrawalService.list(request.chatId), WD_USAGE))
        "add" -> addWithdrawal(request)
        "rm", "del" -> removeWithdrawal(request)
        else -> botError(WD_USAGE)
    }

    private fun addWithdrawal(request: BotRequest): TextResponse {
        val target = withdrawalService.add(request.chatId, request.arg(1, WD_USAGE), request.option("name"), request.rest(2, WD_USAGE))
        return TextResponse(LedgerListFormats.withdrawalAdded(target))
    }

    private fun removeWithdrawal(request: BotRequest): TextResponse {
        val removed = withdrawalService.remove(request.chatId, request.arg(1, WD_USAGE))
        return TextResponse("🏦 ${removed.counterparty} 출금은 이제 결제로 넣지 않는다옹 (넣은 결제는 그대로)")
    }

    companion object {
        private const val WD_USAGE = "/ledger wd [add <받는쪽> <분류> [-name 이름] | rm <받는쪽>] (예: /lg wd add 홍길동 주거/통신 > 월세 -name 월세)"
    }
}
