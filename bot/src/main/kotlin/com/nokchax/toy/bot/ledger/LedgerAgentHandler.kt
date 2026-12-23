package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandHandler
import com.nokchax.toy.bot.command.SubCommand
import com.nokchax.toy.bot.command.SubCommandsOf
import com.nokchax.toy.bot.command.TextResponse
import org.springframework.stereotype.Component

@Component
@SubCommandsOf("ledger")
class LedgerAgentHandler(
    private val agentAnswerer: AgentAnswerer,
) : CommandHandler {

    @SubCommand("agentok", usage = AGENT_OK_USAGE, description = "Claude 가 하려는 작업 실행 (버튼)")
    fun agentApprove(request: BotRequest): TextResponse = agentDecision(request, approve = true)

    @SubCommand("agentno", usage = "/ledger agentno <확인 id>", description = "Claude 가 하려는 작업 그만 (버튼)")
    fun agentDeny(request: BotRequest): TextResponse = agentDecision(request, approve = false)

    private fun agentDecision(request: BotRequest, approve: Boolean): TextResponse {
        val outcome = agentAnswerer.confirm(request.chatId, request.arg(0, AGENT_OK_USAGE), approve)
        return TextResponse(outcome.reply, outcome.buttons)
    }

    companion object {
        private const val AGENT_OK_USAGE = "/ledger agentok <확인 id>"
    }
}
