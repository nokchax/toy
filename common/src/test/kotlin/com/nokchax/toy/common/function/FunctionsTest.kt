package com.nokchax.toy.common.function

import com.nokchax.toy.common.exception.BotException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime

class FunctionsTest {
    private val seoul = ZoneId.of("Asia/Seoul")

    /** UTC 로는 아직 11월 30일인 시각 */
    private val clock = Clock.fixed(Instant.parse("2026-11-30T15:30:00Z"), seoul)

    @Test
    fun `지금 · 오늘 · 이번 달 · 며칠 전은 clock 의 시간대로 정한다`() {
        assertThat(clock.now()).isEqualTo(ZonedDateTime.of(2026, 12, 1, 0, 30, 0, 0, seoul))
        assertThat(clock.today()).isEqualTo(LocalDate.of(2026, 12, 1))
        assertThat(clock.thisMonth()).isEqualTo(YearMonth.of(2026, 12))
        assertThat(clock.daysAgo(7)).isEqualTo(ZonedDateTime.of(2026, 11, 24, 0, 30, 0, 0, seoul))
    }

    @Test
    fun `yyyy-MM-dd 가 아닌 날짜는 거절한다`() {
        assertThat(" 2026-12-01 ".toIsoDate()).isEqualTo(LocalDate.of(2026, 12, 1))
        assertThatThrownBy { "어제".toIsoDate() }.isInstanceOf(BotException::class.java).hasMessage("날짜는 yyyy-MM-dd 로 줘라옹: 어제")
    }

    @Test
    fun `앞뒤 공백을 떼고 남는 글자가 없으면 null 이다`() {
        assertThat(" 봇 ".trimToNull()).isEqualTo("봇")
        assertThat("  ".trimToNull()).isNull()
        assertThat(null.trimToNull()).isNull()
    }

    @Test
    fun `yyyy-MM 이 아닌 달은 null 이다`() {
        assertThat("2026-12".toYearMonthOrNull()).isEqualTo(YearMonth.of(2026, 12))
        assertThat("2026-13".toYearMonthOrNull()).isNull()
        assertThat("".toYearMonthOrNull()).isNull()
    }

    @Test
    fun `달과 날짜를 한국어로 적는다`() {
        assertThat(YearMonth.of(2026, 12).toKoreanText()).isEqualTo("2026년 12월")
        assertThat(LocalDate.of(2026, 12, 25).toKoreanText()).isEqualTo("12월 25일 금요일")
    }

    @Test
    fun `첫 글자는 앞 공백을 빼고, 글자가 없으면 물음표다`() {
        assertThat(" 치과".initial()).isEqualTo("치")
        assertThat(" ".initial()).isEqualTo("?")
    }
}
