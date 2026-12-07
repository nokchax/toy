package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.exception.BotException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.LocalDate

class LedgerTagTest {

    @Test
    fun `기간 끝이 시작보다 앞이면 봇에 보이는 오류로 거부하고 기간을 바꾸지 않는다`() {
        val tag = LedgerTag(1L, "공주여행")

        assertThatThrownBy { tag.changePeriod(LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 4)) }
            .isInstanceOf(BotException::class.java)
            .hasMessage("기간 끝이 시작보다 앞이다옹: 2026-12-05 ~ 2026-12-04")
        assertThat(tag.startsOn).isNull()
        assertThat(tag.endsOn).isNull()
    }

    @Test
    fun `하루짜리 기간은 받는다`() {
        val tag = LedgerTag(1L, "공주여행")

        tag.changePeriod(LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 5))

        assertThat(tag.covers(LocalDate.of(2026, 12, 5))).isTrue()
        assertThat(tag.covers(LocalDate.of(2026, 12, 6))).isFalse()
    }
}
