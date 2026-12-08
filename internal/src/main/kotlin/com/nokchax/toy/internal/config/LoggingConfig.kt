package com.nokchax.toy.internal.config

import com.nokchax.toy.common.logging.RequestLogFilter
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered

@Configuration
class LoggingConfig {
    @Bean
    fun requestLogFilter() = FilterRegistrationBean(RequestLogFilter(skip = { it == "/health" }, streaming = { it.requestURI == "/mcp" }))
        .apply { order = Ordered.HIGHEST_PRECEDENCE }
}
