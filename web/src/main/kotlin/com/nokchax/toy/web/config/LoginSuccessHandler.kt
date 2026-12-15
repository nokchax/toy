package com.nokchax.toy.web.config

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.notification.NotificationMessage
import com.nokchax.toy.common.domain.notification.NotificationRepository
import com.nokchax.toy.common.domain.notification.NotificationsEnqueued
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationEventPublisher
import org.springframework.security.core.Authentication
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

@Component
class LoginSuccessHandler(
    private val toyProperties: ToyProperties,
    private val notificationRepository: NotificationRepository,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
    @Value("\${server.servlet.session.cookie.max-age}") private val loginDuration: Duration,
) : SimpleUrlAuthenticationSuccessHandler("/") {

    init {
        isAlwaysUseDefaultTargetUrl = true
    }

    override fun onAuthenticationSuccess(request: HttpServletRequest, response: HttpServletResponse, authentication: Authentication) {
        request.session.maxInactiveInterval = loginDuration.toSeconds().toInt()
        val now = ZonedDateTime.now(clock)
        notificationRepository.save(NotificationMessage(toyProperties.ownerChatId, message(now, request), nextAttemptAt = now))
        eventPublisher.publishEvent(NotificationsEnqueued)
        super.onAuthenticationSuccess(request, response, authentication)
    }

    private fun message(now: ZonedDateTime, request: HttpServletRequest) = """
        |web 에 로그인했다옹
        |시각: ${now.format(TIME)}
        |IP: ${request.remoteAddr}
        |브라우저: ${request.getHeader("User-Agent") ?: "알 수 없음"}
    """.trimMargin()

    companion object {
        private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }
}
