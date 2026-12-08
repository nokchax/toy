package com.nokchax.toy.external.config

import com.nokchax.toy.common.logging.RequestLogFilter
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered

@Configuration
class LoggingConfig {
    @Bean
    fun requestLogFilter() = FilterRegistrationBean(RequestLogFilter(skip = { it == "/health" || it.endsWith(".css") || it.endsWith(".js") || it == "/favicon.ico" }))
        .apply { order = Ordered.HIGHEST_PRECEDENCE }
}
