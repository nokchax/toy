package com.nokchax.toy.web.config

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder

class VerifyOwnerFilterTest {
    @AfterEach
    fun clear() = SecurityContextHolder.clearContext()

    private fun userAfterRequestFrom(address: String): String? {
        VerifyOwnerFilter().doFilter(MockHttpServletRequest().apply { remoteAddr = address }, MockHttpServletResponse(), MockFilterChain())
        return SecurityContextHolder.getContext().authentication?.name
    }

    @Test
    fun `같은 컴퓨터에서 온 요청만 owner 로 들여보낸다`() {
        assertThat(userAfterRequestFrom("192.0.2.1")).isNull()
        assertThat(userAfterRequestFrom("::1")).isEqualTo("verify-owner")
        assertThat(SecurityContextHolder.getContext().authentication!!.authorities.map { it.authority }).containsExactly("ROLE_OWNER")
    }

    @Test
    fun `이미 로그인했으면 그대로 둔다`() {
        SecurityContextHolder.getContext().authentication = UsernamePasswordAuthenticationToken("someone", null, emptyList())

        assertThat(userAfterRequestFrom("127.0.0.1")).isEqualTo("someone")
    }
}
