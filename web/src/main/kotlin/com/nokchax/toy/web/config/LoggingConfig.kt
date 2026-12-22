package com.nokchax.toy.web.config

import com.nokchax.toy.common.logging.RequestLogFilter
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered

@Configuration
class LoggingConfig {
    @Bean
    fun requestLogFilter() = FilterRegistrationBean(RequestLogFilter(skip = ::isHealthCheckOrStaticFile))
        .apply { order = Ordered.HIGHEST_PRECEDENCE }

    private fun isHealthCheckOrStaticFile(path: String): Boolean = path in SKIPPED_PATHS || SKIPPED_EXTENSIONS.any { path.endsWith(it) }

    companion object {
        private val SKIPPED_PATHS = setOf("/health", "/favicon.ico")
        private val SKIPPED_EXTENSIONS = listOf(".css", ".js")
    }
}
