package com.nokchax.toy.internal.config

import com.nokchax.toy.common.logging.RequestLogFilter
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered

@Configuration
class LoggingConfig {
    /**
     * 요청 로그. API 키 검사(ApiKeyFilter)보다 앞에 둬서 401 도 남긴다.
     * MCP(/mcp)는 응답을 SSE 로 흘려보내서 요청 본문(JSON-RPC)만 남기고, 도구 결과는 McpToolLogAspect 가 남긴다.
     */
    @Bean
    fun requestLogFilter() = FilterRegistrationBean(RequestLogFilter(skip = { it == "/health" }, streaming = { it.requestURI == "/mcp" }))
        .apply { order = Ordered.HIGHEST_PRECEDENCE }
}
