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
    /** 상주 Claude Code 세션 중계 (compose 의 claude-agent). 비어 있으면 쓰지 않는다 */
    val url: String = "",
)

/** ops/claude-agent/server.mjs 의 HTTP API */
@HttpExchange(contentType = "application/json", accept = ["application/json"])
interface ClaudeAgentApi {
    @PostExchange("/chat")
    fun chat(@RequestBody request: AgentChatRequest): AgentReply

    @PostExchange("/confirm")
    fun confirm(@RequestBody request: AgentConfirmRequest): AgentReply
}

data class AgentChatRequest(val chatId: String, val text: String)

data class AgentConfirmRequest(val chatId: String, val confirmId: String, val approve: Boolean)

/**
 * status: ok(text 가 답) · confirm(바꾸는 도구 tool · input 을 실행할지 사람에게 물어야 함, confirmId) · error · disabled(토큰 없음)
 */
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
    /** 한 턴이 도구를 여러 번 부르면 길어질 수 있어 읽기 시간을 넉넉히 (중계 서버의 턴 제한 120초보다 길게) */
    @Bean
    fun claudeAgentApi(properties: ClaudeAgentProperties): ClaudeAgentApi {
        val restClient = RestClient.builder()
            .baseUrl(properties.url.ifBlank { "http://localhost:9" })
            .requestFactory(
                SimpleClientHttpRequestFactory().apply {
                    setConnectTimeout(Duration.ofSeconds(3))
                    setReadTimeout(Duration.ofSeconds(150))
                },
            )
            .build()
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient)).build().createClient(ClaudeAgentApi::class.java)
    }
}

/**
 * 일반 글을 상주 Claude Code 세션에 맡긴다. 쓸 수 없으면(주소 없음 · 토큰 없음 · 연결 실패 · 오류) null → 부른 쪽이 API 라우터 · 규칙으로 처리.
 */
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
