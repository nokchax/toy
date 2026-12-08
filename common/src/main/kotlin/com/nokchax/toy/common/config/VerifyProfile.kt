package com.nokchax.toy.common.config

import org.springframework.boot.EnvironmentPostProcessor
import org.springframework.boot.SpringApplication
import org.springframework.core.Ordered
import org.springframework.core.env.ConfigurableEnvironment
import org.springframework.core.env.Environment
import org.springframework.core.env.Profiles
import java.net.InetAddress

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
