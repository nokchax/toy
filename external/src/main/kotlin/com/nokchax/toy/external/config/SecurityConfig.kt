package com.nokchax.toy.external.config

import com.nokchax.toy.external.hook.HookKeyFilter
import com.nokchax.toy.external.hook.HookProperties
import com.nokchax.toy.external.hook.HookRateLimiter
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.core.userdetails.User
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.security.crypto.factory.PasswordEncoderFactories
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.provisioning.InMemoryUserDetailsManager
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.access.intercept.AuthorizationFilter
import java.time.Clock

private val log = KotlinLogging.logger {}

@ConfigurationProperties("toy.external")
data class ExternalProperties(
    val username: String = "",
    /** 로그인 비밀번호. 비어 있으면 앱이 뜨지 않는다 (공개 페이지라 로그인 없이 띄우지 않는다) */
    val password: String = "",
)

@Configuration
class SecurityConfig {

    /**
     * 폰이 결제 알림을 보내는 /hook 아래 경로는 로그인 대신 키로 막는다.
     * 세션 · CSRF 를 쓰지 않고, 키 검사는 HookKeyFilter 가 한다.
     */
    @Bean
    @Order(1)
    fun hookFilterChain(http: HttpSecurity, properties: HookProperties, clock: Clock): SecurityFilterChain {
        if (properties.apiKey.isBlank()) log.warn { "TOY_HOOK_API_KEY 가 비어 있어 /hook 요청을 모두 거부한다" }
        return http
            .securityMatcher("/hook/**")
            .authorizeHttpRequests { it.anyRequest().permitAll() }
            .csrf { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .requestCache { it.disable() }
            .addFilterBefore(HookKeyFilter(properties, HookRateLimiter(properties.maxRequestsPerMinute, clock)), AuthorizationFilter::class.java)
            .build()
    }

    @Bean
    fun securityFilterChain(http: HttpSecurity): SecurityFilterChain = http
        .authorizeHttpRequests {
            it.requestMatchers("/health").permitAll()
            it.anyRequest().authenticated()
        }
        .formLogin { it.defaultSuccessUrl("/", true) }
        .logout { it.logoutSuccessUrl("/login?logout") }
        .build()

    @Bean
    fun passwordEncoder(): PasswordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder()

    @Bean
    fun userDetailsService(properties: ExternalProperties, encoder: PasswordEncoder): UserDetailsService {
        check(properties.username.isNotBlank() && properties.password.isNotBlank()) {
            "TOY_EXTERNAL_USERNAME / TOY_EXTERNAL_PASSWORD 가 비어 있다. 공개 페이지라 로그인 계정 없이 띄우지 않는다"
        }
        val user = User.withUsername(properties.username)
            .password(encoder.encode(properties.password))
            .roles("OWNER")
            .build()
        return InMemoryUserDetailsManager(user)
    }
}
