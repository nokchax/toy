package com.nokchax.toy.common.ledger

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** 사람이 옮겨 넣는 알림의 받은 시각 (ledger_add_raw_message · /lg rawadd) */
class ReceivedAtTest {
    private val seoul = ZoneId.of("Asia/Seoul")
    private val now = ZonedDateTime.of(2026, 12, 3, 9, 0, 0, 0, seoul)

    private fun parse(text: String) = LedgerIngestService.parseReceivedAt(text, now)

    @Test
    fun `연도까지 적으면 그대로, 월-일만 적으면 올해로 읽고 미래면 작년이다`() {
        assertThat(parse("2026-12-03 06:00")).isEqualTo(ZonedDateTime.of(2026, 12, 3, 6, 0, 0, 0, seoul))
        assertThat(parse("12-03 06:00")).isEqualTo(ZonedDateTime.of(2026, 12, 3, 6, 0, 0, 0, seoul))
        assertThat(parse(" 12.3 6:05 ")).isEqualTo(ZonedDateTime.of(2026, 12, 3, 6, 5, 0, 0, seoul))
        assertThat(parse("12/31 23:00")).isEqualTo(ZonedDateTime.of(2025, 12, 31, 23, 0, 0, 0, seoul))
    }

    @Test
    fun `못 읽는 시각은 null`() {
        assertThat(parse("어제")).isNull()
        assertThat(parse("13-01 06:00")).isNull()
        assertThat(parse("12-03")).isNull()
    }
}
