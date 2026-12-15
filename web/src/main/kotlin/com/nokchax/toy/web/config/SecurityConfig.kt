package com.nokchax.toy.web.config

import com.nokchax.toy.common.config.VerifyProfile
import com.nokchax.toy.web.hook.HookKeyFilter
import com.nokchax.toy.web.hook.HookProperties
import com.nokchax.toy.web.hook.HookRateLimiter
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.core.env.Environment
import org.springframework.core.env.Profiles
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.access.intercept.AuthorizationFilter
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler
import org.springframework.stereotype.Component
import java.time.Clock

private val log = KotlinLogging.logger {}

@ConfigurationProperties("toy.web")
data class WebProperties(
    /** 네이버 로그인 API 가 주는 회원 id 는 앱마다 다르다 */
    val naverAllowedIds: Set<String> = emptySet(),
)

@Configuration
class SecurityConfig {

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
    fun securityFilterChain(
        http: HttpSecurity,
        naverUserService: NaverUserService,
        loginSuccessHandler: LoginSuccessHandler,
        environment: Environment,
    ): SecurityFilterChain = http
        .also {
            if (environment.acceptsProfiles(Profiles.of(VerifyProfile.NAME))) {
                log.warn { "verify 프로필: 로그인 없이 owner 로 들여보낸다 (루프백 요청만)" }
                it.addFilterBefore(VerifyOwnerFilter(), AuthorizationFilter::class.java)
            }
        }
        .authorizeHttpRequests {
            it.requestMatchers("/health", "/login", "/style.css", "/swipe.js").permitAll()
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

@Component
class NaverUserService(
    private val properties: WebProperties,
) : OAuth2UserService<OAuth2UserRequest, OAuth2User> {
    private val delegate = DefaultOAuth2UserService()

    override fun loadUser(request: OAuth2UserRequest): OAuth2User = toOwner(delegate.loadUser(request).attributes)

    fun toOwner(attributes: Map<String, Any?>): OAuth2User {
        val response = attributes["response"] as? Map<*, *> ?: throw denied("네이버 응답에 회원 정보가 없다옹")
        val id = response["id"]?.toString().orEmpty()
        val allowed = properties.naverAllowedIds.map { it.trim() }.filter { it.isNotEmpty() }
        if (id.isEmpty() || id !in allowed) {
            log.warn { "web login denied: naver account not allowed" }
            throw denied("허용되지 않은 네이버 계정이다옹 (id: $id). 본인 계정이면 .env 의 TOY_EXTERNAL_NAVER_ALLOWED_IDS 에 이 id 를 넣고 web 을 다시 띄워줘라옹")
        }
        return DefaultOAuth2User(listOf(SimpleGrantedAuthority("ROLE_OWNER")), mapOf("id" to id), "id")
    }

    private fun denied(message: String) = OAuth2AuthenticationException(OAuth2Error("access_denied"), message)
}
