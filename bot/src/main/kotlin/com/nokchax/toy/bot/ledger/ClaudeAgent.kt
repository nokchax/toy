package com.nokchax.toy.bot.ledger

import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClientException

@Component
class ClaudeAgent(
    private val api: ClaudeAgentApi,
    private val properties: ClaudeAgentProperties,
) {
    private val log = KotlinLogging.logger {}

    val enabled: Boolean get() = properties.url.isNotBlank()

    fun chat(chatId: Long, text: String): AgentReply? = call("글") { api.chat(AgentChatRequest(chatId.toString(), text)) }

    fun confirm(chatId: Long, confirmId: String, approve: Boolean): AgentReply? = call("확인") { api.confirm(AgentConfirmRequest(chatId.toString(), confirmId, approve)) }

    private fun call(what: String, block: () -> AgentReply): AgentReply? {
        if (!enabled) return null
        val reply = try {
            block()
        } catch (e: RestClientException) {
            log.warn { "claude-agent 에 $what 을(를) 넘기지 못함: ${e.javaClass.simpleName} ${e.message}" }
            return null
        }
        if (reply.status in HANDLED) return reply
        log.warn { "claude-agent 가 $what 을(를) 처리하지 못함 (${reply.status}): ${reply.message}" }
        return null
    }

    companion object {
        private val HANDLED = setOf("ok", "confirm")
    }
}
