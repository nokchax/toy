package com.nokchax.toy.internal.calendar

import com.nokchax.toy.common.apilog.ApiCallLogInterceptor
import com.nokchax.toy.common.apilog.ApiCallLogService
import com.nokchax.toy.common.domain.apilog.ApiProvider
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpMethod
import org.springframework.http.HttpRequest
import org.springframework.http.client.BufferingClientHttpRequestFactory
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.web.client.RestClient
import org.springframework.web.client.support.RestClientAdapter
import org.springframework.web.service.invoker.HttpServiceProxyFactory
import java.net.http.HttpClient
import java.time.Clock
import java.time.Duration

@Configuration
class CalendarConfig {
    /**
     * 요청마다 서비스 계정 토큰을 붙이고, 호출은 api_call_logs 에 남긴다 (토큰 발급 호출은 남기지 않는다).
     * PATCH 를 쓰므로 JDK HttpClient 로 보낸다 (HttpURLConnection 은 PATCH 를 못 보낸다).
     */
    @Bean
    fun googleCalendarApi(properties: CalendarProperties, apiCallLogService: ApiCallLogService, clock: Clock): GoogleCalendarApi {
        val auth = GoogleServiceAccountAuth(properties.serviceAccountKey, SCOPE, clock, RestClient.builder().requestFactory(requestFactory()).build())
        val restClient = RestClient.builder()
            .baseUrl(properties.baseUrl)
            .requestFactory(BufferingClientHttpRequestFactory(requestFactory()))
            .requestInterceptor { request, body, execution ->
                request.headers.setBearerAuth(auth.accessToken())
                execution.execute(request, body)
            }
            .requestInterceptor(ApiCallLogInterceptor(ApiProvider.GOOGLE_CALENDAR, ::operation, apiCallLogService::record))
            .build()
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient)).build().createClient(GoogleCalendarApi::class.java)
    }

    private fun requestFactory() = JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()).apply {
        setReadTimeout(Duration.ofSeconds(20))
    }

    companion object {
        /** 일정 읽기 · 쓰기만 (캘린더 자체 설정 · 공유는 못 바꾼다) */
        const val SCOPE = "https://www.googleapis.com/auth/calendar.events"

        /** 주소에는 캘린더 id(이메일)가 들어 있어서 호출 이름만 남긴다 */
        internal fun operation(request: HttpRequest): String = when (request.method) {
            HttpMethod.GET -> if (request.uri.path.endsWith("/events")) "events.list" else "events.get"
            HttpMethod.POST -> "events.insert"
            HttpMethod.PATCH -> "events.patch"
            HttpMethod.DELETE -> "events.delete"
            else -> "events.${request.method.name().lowercase()}"
        }
    }
}
