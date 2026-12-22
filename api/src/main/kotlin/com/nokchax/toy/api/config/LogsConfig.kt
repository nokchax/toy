package com.nokchax.toy.api.config

import com.nokchax.toy.api.logs.OpenSearchApi
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import org.springframework.web.client.support.RestClientAdapter
import org.springframework.web.service.invoker.HttpServiceProxyFactory
import java.time.Duration

@Configuration
class LogsConfig {
    @Bean
    fun openSearchApi(properties: ApiProperties): OpenSearchApi {
        val adapter = RestClientAdapter.create(restClient(properties.logsUrl.ifBlank { UNUSED_URL }))
        return HttpServiceProxyFactory.builderFor(adapter).build().createClient(OpenSearchApi::class.java)
    }

    private fun restClient(baseUrl: String): RestClient = RestClient.builder()
        .baseUrl(baseUrl)
        .requestFactory(requestFactory())
        .build()

    private fun requestFactory() = SimpleClientHttpRequestFactory().apply {
        setConnectTimeout(Duration.ofSeconds(3))
        setReadTimeout(Duration.ofSeconds(20))
    }

    companion object {
        /** 주소가 없으면 LogSearchService 가 부르기 전에 거절한다. 빈을 만들 때만 쓰는 자리 채움 주소 */
        private const val UNUSED_URL = "http://localhost:9"
    }
}
