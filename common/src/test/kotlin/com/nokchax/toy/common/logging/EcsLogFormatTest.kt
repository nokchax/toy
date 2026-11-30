package com.nokchax.toy.common.logging

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.LoggingEvent
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.slf4j.MDC
import org.slf4j.event.KeyValuePair
import org.springframework.boot.logging.logback.StructuredLogEncoder
import org.springframework.core.env.Environment
import org.springframework.mock.env.MockEnvironment

/** 운영 파일 로그와 같은 인코더(ECS)로 찍어서, MDC 필드와 앱 이름이 JSON 필드로 들어가는지 본다 (toy-common.yaml 의 logging.structured) */
class EcsLogFormatTest {
    @Test
    fun `MDC 필드와 앱 이름이 JSON 필드로 들어간다`() {
        val context = LoggerContext().apply {
            setMDCAdapter(MDC.getMDCAdapter())
            putObject(Environment::class.java.name, MockEnvironment().withProperty("spring.application.name", "toy-bot"))
        }
        val encoder = StructuredLogEncoder().apply {
            this.context = context
            setFormat("ecs")
            start()
        }

        val json = withLogFields(LogFields.TRANSACTION_ID to 6L, LogFields.JOB to "ledger-interpret") {
            val event = LoggingEvent("test", context.getLogger("com.nokchax.toy.Test"), Level.INFO, "답을 품목 2개로 바꿈", null, null)
            event.addKeyValuePair(KeyValuePair("requestBody", "{\"a\":1}"))
            event.addKeyValuePair(KeyValuePair("elapsedTime", 5L))
            String(encoder.encode(event), Charsets.UTF_8)
        }
        MDC.clear()

        assertThat(json).contains("\"transactionId\":\"6\"", "\"job\":\"ledger-interpret\"", "\"service\":{\"name\":\"toy-bot\"}", "\"level\":\"INFO\"", "답을 품목 2개로 바꿈")
        // payload 필드는 camelCase 한 단계 이름 그대로, 숫자는 숫자로
        assertThat(json).contains("\"requestBody\":\"{\\\"a\\\":1}\"", "\"elapsedTime\":5")
    }
}
