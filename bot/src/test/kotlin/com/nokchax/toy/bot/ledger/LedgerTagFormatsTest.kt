package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.ledger.tag.TagView
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.LocalDate

class LedgerTagFormatsTest {
    private val start = LocalDate.of(2026, 12, 5)

    private fun changed(startsOn: LocalDate?, endsOn: LocalDate?) = LedgerTagFormats.changed(TagView("공주여행", startsOn, endsOn, payments = 2, added = 1), "붙였다옹")

    @Test
    fun `태그의 기간은 월과 일로 적고, 하루면 한 번만, 기간이 없으면 적지 않는다`() {
        assertThat(changed(start, LocalDate.of(2027, 1, 7))).isEqualTo("🔖 공주여행 (12/5~1/7) 붙였다옹 (붙은 결제 2건)\n보기: /lg tag 공주여행")
        assertThat(changed(start, start)).startsWith("🔖 공주여행 (12/5) 붙였다옹")
        assertThat(changed(null, null)).startsWith("🔖 공주여행 붙였다옹")
    }
}
