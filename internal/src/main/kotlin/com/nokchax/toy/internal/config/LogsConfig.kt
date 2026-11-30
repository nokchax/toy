package com.nokchax.toy.internal.config

import com.nokchax.toy.internal.logs.OpenSearchApi
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import org.springframework.web.client.support.RestClientAdapter
import org.springframework.web.service.invoker.HttpServiceProxyFactory
import java.time.Duration

@Configuration
class LogsConfig {
    /** 주소가 비어 있으면 아무 데도 붙지 않는 주소로 만든다 (LogSearchService 가 먼저 막는다) */
    @Bean
    fun openSearchApi(properties: InternalProperties): OpenSearchApi {
        val restClient = RestClient.builder()
            .baseUrl(properties.logsUrl.ifBlank { "http://localhost:9" })
            .requestFactory(
                SimpleClientHttpRequestFactory().apply {
                    setConnectTimeout(Duration.ofSeconds(3))
                    setReadTimeout(Duration.ofSeconds(20))
                },
            )
            .build()
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient)).build().createClient(OpenSearchApi::class.java)
    }
}
