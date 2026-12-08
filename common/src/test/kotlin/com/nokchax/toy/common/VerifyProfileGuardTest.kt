package com.nokchax.toy.common

import com.nokchax.toy.common.config.VerifyProfile
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.SpringApplication
import org.springframework.mock.env.MockEnvironment

/** 운영 보호: verify 프로필은 운영 설정(dev · prod 프로필, MySQL, 루프백이 아닌 주소)과 함께 켜지지 않는다 */
class VerifyProfileGuardTest {

    private fun env(vararg profiles: String) = MockEnvironment().apply { setActiveProfiles(*profiles) }

    private val h2 = "jdbc:h2:file:./data/toy;MODE=MySQL"

    @Test
    fun `로컬 H2 · 루프백이면 켜진다`() {
        assertThatCode { VerifyProfile.check(env("local", "verify"), h2, "127.0.0.1") }.doesNotThrowAnyException()
    }

    @Test
    fun `dev · prod 프로필과 함께면 뜨지 않는다`() {
        listOf("dev", "prod").forEach { profile ->
            assertThatThrownBy { VerifyProfile.check(env(profile, "verify"), h2, "127.0.0.1") }.hasMessageContaining("dev · prod")
        }
    }

    @Test
    fun `시작할 때(빈을 만들기 전) verify 프로필이 켜졌을 때만 본다`() {
        val guard = VerifyProfile()
        val prod = env("prod", "verify").withProperty("spring.datasource.url", "jdbc:mysql://db:3306/toy").withProperty("server.address", "0.0.0.0")
        assertThatThrownBy { guard.postProcessEnvironment(prod, SpringApplication()) }.hasMessageContaining("dev · prod")

        // 운영(verify 없음)에서는 아무것도 하지 않는다
        val plainProd = env("prod").withProperty("spring.datasource.url", "jdbc:mysql://db:3306/toy")
        assertThatCode { guard.postProcessEnvironment(plainProd, SpringApplication()) }.doesNotThrowAnyException()
    }

    @Test
    fun `META-INF spring factories 에 등록돼 있다`() {
        val factories = javaClass.classLoader.getResources("META-INF/spring.factories").toList().joinToString("\n") { it.readText() }
        assertThat(factories).contains("com.nokchax.toy.common.config.VerifyProfile")
    }

    @Test
    fun `MySQL 이면 뜨지 않는다`() {
        assertThatThrownBy { VerifyProfile.check(env("local", "verify"), "jdbc:mysql://db:3306/toy", "127.0.0.1") }.hasMessageContaining("H2")
    }

    @Test
    fun `루프백이 아닌 주소 · 주소 없음이면 뜨지 않는다`() {
        listOf("0.0.0.0", "192.168.0.10", null).forEach { address ->
            assertThatThrownBy { VerifyProfile.check(env("local", "verify"), h2, address) }.hasMessageContaining("server.address")
        }
    }
}
