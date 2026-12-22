package com.nokchax.toy.bot.ledger

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.client.RestClient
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
