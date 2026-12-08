package com.nokchax.toy.common.config

import org.springframework.boot.EnvironmentPostProcessor
import org.springframework.boot.SpringApplication
import org.springframework.core.Ordered
import org.springframework.core.env.ConfigurableEnvironment
import org.springframework.core.env.Environment
import org.springframework.core.env.Profiles
import java.net.InetAddress

/**
 * `verify` 프로필: 에이전트 검증(.claude/skills/verify-toy)용 로컬 인스턴스에서만 켜는 프로필.
 * 켜지면 로그인 없이 owner 로 화면을 열고(external), 가짜 텔레그램 업데이트를 받는 입구가 열린다(bot).
 *
 * 운영에 실수로 켜지지 않게 시작할 때 막는다:
 * - `dev` · `prod` 프로필과 함께 켜지면 뜨지 않는다 (NAS 의 .env 는 dev)
 * - DB 가 H2 가 아니면 뜨지 않는다 (운영 MySQL 에 붙은 채로 열리지 않게)
 * - `server.address` 가 루프백(127.0.0.1)이 아니면 뜨지 않는다 (집 안 네트워크에서 로그인 없이 열리지 않게)
 *
 * 설정을 다 읽은 직후, 빈을 만들기 전에 본다 (META-INF/spring.factories). 그래서 막힐 때는 DB 연결 · Flyway 도 시작하지 않는다.
 */
class VerifyProfile :
    EnvironmentPostProcessor,
    Ordered {

    override fun postProcessEnvironment(environment: ConfigurableEnvironment, application: SpringApplication) {
        if (!environment.acceptsProfiles(Profiles.of(NAME))) return
        check(environment, environment.getProperty("spring.datasource.url"), environment.getProperty("server.address"))
    }

    // 설정 파일(application-*.yaml · .env)을 읽는 처리 뒤에 돈다
    override fun getOrder(): Int = Ordered.LOWEST_PRECEDENCE

    companion object {
        const val NAME = "verify"

        fun check(environment: Environment, datasourceUrl: String?, serverAddress: String?) {
            require(!environment.acceptsProfiles(Profiles.of("dev | prod"))) {
                "verify 프로필은 dev · prod 프로필과 함께 켤 수 없다 (운영 보호)"
            }
            require(datasourceUrl?.startsWith("jdbc:h2:") == true) {
                "verify 프로필은 H2 DB 에서만 켤 수 있다 (운영 보호): ${datasourceUrl?.substringBefore(':', "")}"
            }
            val loopback = serverAddress?.let { runCatching { InetAddress.getByName(it).isLoopbackAddress }.getOrDefault(false) } ?: false
            require(loopback) { "verify 프로필은 server.address=127.0.0.1 일 때만 켤 수 있다 (운영 보호): $serverAddress" }
        }
    }
}
