package com.nokchax.toy.web.config

import com.nokchax.toy.common.config.VerifyProfile
import com.nokchax.toy.web.hook.HookKeyFilter
import com.nokchax.toy.web.hook.HookProperties
import com.nokchax.toy.web.hook.HookRateLimiter
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.core.env.Environment
import org.springframework.core.env.Profiles
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.access.intercept.AuthorizationFilter
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler
import java.time.Clock

private val log = KotlinLogging.logger {}

@Configuration
class SecurityConfig {

    @Bean
    @Order(1)
    fun hookFilterChain(http: HttpSecurity, properties: HookProperties, clock: Clock): SecurityFilterChain {
        if (properties.apiKey.isBlank()) log.warn { "TOY_HOOK_API_KEY 가 비어 있어 /hook 요청을 모두 거부한다" }
        val rateLimiter = HookRateLimiter(properties.maxRequestsPerMinute, clock)
        return http
            .securityMatcher("/hook/**")
            .authorizeHttpRequests { it.anyRequest().permitAll() }
            .csrf { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .requestCache { it.disable() }
            .addFilterBefore(HookKeyFilter(properties, rateLimiter), AuthorizationFilter::class.java)
            .build()
    }

    @Bean
    fun securityFilterChain(
        http: HttpSecurity,
        naverUserService: NaverUserService,
        loginSuccessHandler: LoginSuccessHandler,
        environment: Environment,
    ): SecurityFilterChain {
        if (environment.acceptsProfiles(Profiles.of(VerifyProfile.NAME))) letOwnerInWithoutLogin(http)
        return http
            .authorizeHttpRequests {
                it.requestMatchers("/health", "/login", "/style.css", "/swipe.js").permitAll()
                it.requestMatchers(*INSTALL_PATHS).permitAll()
                it.anyRequest().authenticated()
            }
            .oauth2Login {
                it.loginPage("/login")
                it.userInfoEndpoint { endpoint -> endpoint.userService(naverUserService) }
                it.successHandler(loginSuccessHandler)
                it.failureHandler(SimpleUrlAuthenticationFailureHandler("/login?error"))
            }
            .logout { it.logoutSuccessUrl("/login?logout") }
            .build()
    }

    private fun letOwnerInWithoutLogin(http: HttpSecurity) {
        log.warn { "verify 프로필: 로그인 없이 owner 로 들여보낸다 (루프백 요청만)" }
        http.addFilterBefore(VerifyOwnerFilter(), AuthorizationFilter::class.java)
    }

    companion object {
        /** 홈 화면에 앱으로 추가할 때 브라우저가 로그인 쿠키 없이 읽는 것 */
        private val INSTALL_PATHS = arrayOf("/manifest.json", "/sw.js", "/pwa.js", "/icons/**")
    }
}
