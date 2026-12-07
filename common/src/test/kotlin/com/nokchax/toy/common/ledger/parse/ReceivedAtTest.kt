package com.nokchax.toy.common.ledger.parse

import com.nokchax.toy.common.ledger.parse.NotificationFixture.at
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.ZonedDateTime

/** 사람이 옮겨 넣는 알림의 받은 시각 (ledger_add_raw_message · /lg rawadd) */
class ReceivedAtTest {
    private val now = at(12, 3, 9, 0)

    @ParameterizedTest(name = "\"{0}\" → {1}")
    @MethodSource("readable")
    fun `연도까지 적으면 그대로, 월-일만 적으면 올해로 읽고 미래면 작년이다`(text: String, expected: ZonedDateTime) {
        assertThat(ReceivedAt.parse(text, now)).isEqualTo(expected)
    }

    @ParameterizedTest
    @ValueSource(strings = ["어제", "13-01 06:00", "12-03"])
    fun `못 읽는 시각은 null`(text: String) {
        assertThat(ReceivedAt.parse(text, now)).isNull()
    }

    companion object {
        @JvmStatic
        fun readable(): List<Arguments> = listOf(
            arguments("2026-12-03 06:00", at(12, 3, 6, 0)),
            arguments("12-03 06:00", at(12, 3, 6, 0)),
            arguments(" 12.3 6:05 ", at(12, 3, 6, 5)),
            arguments("12/31 23:00", at(12, 31, 23, 0, year = 2025)),
        )
    }
}
