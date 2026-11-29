package com.nokchax.toy.external.config

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.security.oauth2.core.OAuth2AuthenticationException

/** 네이버 회원 정보 응답에서 허용한 계정만 들여보낸다 (네이버를 부르지 않는다) */
class NaverUserServiceTest {
    private val service = NaverUserService(ExternalProperties(naverAllowedIds = setOf(" owner-id ", "")))

    private fun naver(id: String) = mapOf("resultcode" to "00", "message" to "success", "response" to mapOf("id" to id, "name" to "홍길동"))

    @Test
    fun `허용한 id 면 들여보내고, 이름 같은 다른 정보는 남기지 않는다`() {
        val user = service.toOwner(naver("owner-id"))

        assertThat(user.name).isEqualTo("owner-id")
        assertThat(user.attributes).containsOnlyKeys("id")
        assertThat(user.authorities.map { it.authority }).containsExactly("ROLE_OWNER")
    }

    @Test
    fun `허용하지 않은 계정은 그 id 를 알려 주며 막는다`() {
        assertThatThrownBy { service.toOwner(naver("stranger-id")) }
            .isInstanceOf(OAuth2AuthenticationException::class.java)
            .hasMessageContaining("id: stranger-id")
            .hasMessageContaining("TOY_EXTERNAL_NAVER_ALLOWED_IDS")
    }

    @Test
    fun `허용 목록이 비어 있으면 아무도 못 들어온다`() {
        assertThatThrownBy { NaverUserService(ExternalProperties()).toOwner(naver("owner-id")) }.isInstanceOf(OAuth2AuthenticationException::class.java)
        assertThatThrownBy { service.toOwner(mapOf("resultcode" to "024")) }.isInstanceOf(OAuth2AuthenticationException::class.java)
    }
}
