package com.nokchax.toy.web.config

import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.stereotype.Component

private val log = KotlinLogging.logger {}

@Component
class NaverUserService(
    private val properties: WebProperties,
) : OAuth2UserService<OAuth2UserRequest, OAuth2User> {
    private val delegate = DefaultOAuth2UserService()

    override fun loadUser(request: OAuth2UserRequest): OAuth2User = toOwner(delegate.loadUser(request).attributes)

    fun toOwner(attributes: Map<String, Any?>): OAuth2User {
        val id = naverId(attributes)
        if (!properties.allows(id)) {
            log.warn { "web login denied: naver account not allowed" }
            throw denied("허용되지 않은 네이버 계정이다옹 (id: $id). 본인 계정이면 .env 의 TOY_EXTERNAL_NAVER_ALLOWED_IDS 에 이 id 를 넣고 web 을 다시 띄워줘라옹")
        }
        return DefaultOAuth2User(listOf(SimpleGrantedAuthority(OWNER_ROLE)), mapOf("id" to id), "id")
    }

    private fun naverId(attributes: Map<String, Any?>): String {
        val response = attributes["response"] as? Map<*, *> ?: throw denied("네이버 응답에 회원 정보가 없다옹")
        return response["id"]?.toString().orEmpty()
    }

    private fun denied(message: String) = OAuth2AuthenticationException(OAuth2Error("access_denied"), message)

    companion object {
        const val OWNER_ROLE = "ROLE_OWNER"
    }
}
