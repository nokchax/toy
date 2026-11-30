package com.nokchax.toy.internal.config

import com.nokchax.toy.common.logging.RequestLogFilter
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered

@Configuration
class LoggingConfig {
    /** 요청 로그. API 키 검사(ApiKeyFilter)보다 앞에 둬서 401 도 남긴다. MCP 도구 호출은 McpToolLogAspect 가 따로 남긴다 */
    @Bean
    fun requestLogFilter() = FilterRegistrationBean(RequestLogFilter { it == "/health" }).apply { order = Ordered.HIGHEST_PRECEDENCE }
}
