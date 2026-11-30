package com.nokchax.toy.common.logging

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.slf4j.MDC

class LogContextTest {
    @Test
    fun `안에서만 필드를 붙이고, null 은 붙이지 않고, 끝나면 바깥 값으로 되돌린다`() {
        withLogFields(LogFields.TRANSACTION_ID to 1L) {
            withLogFields(LogFields.TRANSACTION_ID to 2L, LogFields.QUESTION_ID to null) {
                assertThat(MDC.get(LogFields.TRANSACTION_ID)).isEqualTo("2")
                assertThat(MDC.get(LogFields.QUESTION_ID)).isNull()
            }
            assertThat(MDC.get(LogFields.TRANSACTION_ID)).isEqualTo("1")
        }
        assertThat(MDC.get(LogFields.TRANSACTION_ID)).isNull()
    }

    @Test
    fun `예외가 나도 되돌리고, 작업마다 runId 가 다르다`() {
        assertThatThrownBy { withLogFields(LogFields.CRAWL_ID to 3L) { error("boom") } }.hasMessage("boom")
        assertThat(MDC.get(LogFields.CRAWL_ID)).isNull()

        val first = inJob("a") { MDC.get(LogFields.RUN_ID) }
        val second = inJob("a") { MDC.get(LogFields.RUN_ID) }
        assertThat(first).isNotEqualTo(second).hasSize(8)
        assertThat(MDC.get(LogFields.JOB)).isNull()
    }
}
