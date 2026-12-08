package com.nokchax.toy.external.config

import com.nokchax.toy.common.config.VerifyProfile
import com.nokchax.toy.external.hook.HookKeyFilter
import com.nokchax.toy.external.hook.HookProperties
import com.nokchax.toy.external.hook.HookRateLimiter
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

@ConfigurationProperties("toy.external")
data class ExternalProperties(
    /**
     * 로그인을 허용할 네이버 회원 고유 id (네이버 로그인 API 가 주는 id, 앱마다 다르다).
     * 비어 있으면 아무도 들어오지 못하고, 로그인을 시도하면 로그인 화면에 그 계정의 id 를 보여 준다.
     */
    val naverAllowedIds: Set<String> = emptySet(),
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

    /**
     * 웹 페이지는 네이버 로그인으로만 들어온다 (아이디 · 비밀번호 로그인 없음).
     * 네이버 계정이면 누구나 네이버 인증은 통과하므로, 허용한 회원 id 인지 NaverUserService 가 본다.
     * 네이버 client id 가 비어 있으면 Spring 이 앱을 띄우지 않는다 (공개 페이지라 로그인 없이 띄우지 않는다).
     */
    @Bean
    fun securityFilterChain(http: HttpSecurity, naverUserService: NaverUserService, environment: Environment): SecurityFilterChain = http
        .also {
            // 에이전트 검증용 로컬 인스턴스에서만: 로그인 없이 owner 로 (VerifyProfile 이 운영에서 켜지지 않게 막는다)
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
            it.defaultSuccessUrl("/", true)
            // 실패 이유(허용되지 않은 계정의 id 등)를 세션에 남겨 로그인 화면에서 보여 준다
            it.failureHandler(SimpleUrlAuthenticationFailureHandler("/login?error"))
        }
        .logout { it.logoutSuccessUrl("/login?logout") }
        .build()
}

/** 네이버 회원 정보(`/v1/nid/me` 의 response)에서 고유 id 를 꺼내 허용한 계정만 들여보낸다 */
@Component
class NaverUserService(
    private val properties: ExternalProperties,
) : OAuth2UserService<OAuth2UserRequest, OAuth2User> {
    private val delegate = DefaultOAuth2UserService()

    override fun loadUser(request: OAuth2UserRequest): OAuth2User = toOwner(delegate.loadUser(request).attributes)

    fun toOwner(attributes: Map<String, Any?>): OAuth2User {
        val response = attributes["response"] as? Map<*, *> ?: throw denied("네이버 응답에 회원 정보가 없다옹")
        val id = response["id"]?.toString().orEmpty()
        val allowed = properties.naverAllowedIds.map { it.trim() }.filter { it.isNotEmpty() }
        if (id.isEmpty() || id !in allowed) {
            log.warn { "external login denied: naver account not allowed" }
            throw denied("허용되지 않은 네이버 계정이다옹 (id: $id). 본인 계정이면 .env 의 TOY_EXTERNAL_NAVER_ALLOWED_IDS 에 이 id 를 넣고 external 을 다시 띄워줘라옹")
        }
        return DefaultOAuth2User(listOf(SimpleGrantedAuthority("ROLE_OWNER")), mapOf("id" to id), "id")
    }

    private fun denied(message: String) = OAuth2AuthenticationException(OAuth2Error("access_denied"), message)
}
