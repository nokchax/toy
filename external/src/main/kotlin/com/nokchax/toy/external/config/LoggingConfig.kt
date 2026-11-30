package com.nokchax.toy.external.config

import com.nokchax.toy.common.logging.RequestLogFilter
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered

@Configuration
class LoggingConfig {
    /** 요청 로그. Spring Security · 훅 키 검사보다 앞에 둬서 막힌 요청도 남긴다. 상태 확인 · 정적 파일은 뺀다 */
    @Bean
    fun requestLogFilter() = FilterRegistrationBean(RequestLogFilter(skip = { it == "/health" || it.endsWith(".css") || it.endsWith(".js") || it == "/favicon.ico" }))
        .apply { order = Ordered.HIGHEST_PRECEDENCE }
}
