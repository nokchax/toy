package com.nokchax.toy.common.calendar

import com.nokchax.toy.common.apilog.ApiCallLogInterceptor
import com.nokchax.toy.common.apilog.ApiCallLogService
import com.nokchax.toy.common.domain.apilog.ApiProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass
import org.springframework.boot.context.properties.EnableConfigurationProperties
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
@ConditionalOnClass(name = ["org.springframework.web.client.RestClient"])
@EnableConfigurationProperties(CalendarProperties::class)
class CalendarConfig {
    /**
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

    @Bean
    fun calendarService(api: GoogleCalendarApi, properties: CalendarProperties, clock: Clock) = CalendarService(api, properties, clock)

    private fun requestFactory() = JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()).apply {
        setReadTimeout(Duration.ofSeconds(20))
    }

    companion object {
        const val SCOPE = "https://www.googleapis.com/auth/calendar.events"

        internal fun operation(request: HttpRequest): String = when (request.method) {
            HttpMethod.GET -> if (request.uri.path.endsWith("/events")) "events.list" else "events.get"
            HttpMethod.POST -> "events.insert"
            HttpMethod.PATCH -> "events.patch"
            HttpMethod.DELETE -> "events.delete"
            else -> "events.${request.method.name().lowercase()}"
        }
    }
}
