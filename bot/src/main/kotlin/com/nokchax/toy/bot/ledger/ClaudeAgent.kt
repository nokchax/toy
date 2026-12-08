package com.nokchax.toy.bot.ledger

import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.support.RestClientAdapter
import org.springframework.web.service.annotation.HttpExchange
import org.springframework.web.service.annotation.PostExchange
import org.springframework.web.service.invoker.HttpServiceProxyFactory
import java.time.Duration

@ConfigurationProperties("toy.ledger.agent")
data class ClaudeAgentProperties(
    val url: String = "",
)

@HttpExchange(contentType = "application/json", accept = ["application/json"])
interface ClaudeAgentApi {
    @PostExchange("/chat")
    fun chat(@RequestBody request: AgentChatRequest): AgentReply

    @PostExchange("/confirm")
    fun confirm(@RequestBody request: AgentConfirmRequest): AgentReply
}

data class AgentChatRequest(val chatId: String, val text: String)

data class AgentConfirmRequest(val chatId: String, val confirmId: String, val approve: Boolean)

data class AgentReply(
    val status: String,
    val text: String? = null,
    val confirmId: String? = null,
    val tool: String? = null,
    val input: Map<String, Any?>? = null,
    val message: String? = null,
)

@Configuration
class ClaudeAgentConfig {
    @Bean
    fun claudeAgentApi(properties: ClaudeAgentProperties): ClaudeAgentApi {
        val restClient = RestClient.builder()
            .baseUrl(properties.url.ifBlank { "http://localhost:9" })
            .requestFactory(
                SimpleClientHttpRequestFactory().apply {
                    setConnectTimeout(Duration.ofSeconds(3))
                    setReadTimeout(AGENT_TURN_LIMIT_WITH_MARGIN)
                },
            )
            .build()
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient)).build().createClient(ClaudeAgentApi::class.java)
    }

    companion object {
        private val AGENT_TURN_LIMIT_WITH_MARGIN: Duration = Duration.ofSeconds(150)
    }
}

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
        return when (reply.status) {
            "ok", "confirm" -> reply

            else -> {
                log.warn { "claude-agent 가 $what 을(를) 처리하지 못함 (${reply.status}): ${reply.message}" }
                null
            }
        }
    }
}
