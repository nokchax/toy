package com.nokchax.toy.web.web

import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.ledger.query.TransactionView
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime

class LedgerCalendarTest {
    private val november = YearMonth.of(2026, 11)
    private val today = LocalDate.of(2026, 11, 30)

    private fun paid(at: String, krw: String?, amount: String = krw ?: "10", currency: String = if (krw == null) "USD" else "KRW", canceled: Boolean = false) = TransactionView(
        id = 1,
        paidAt = ZonedDateTime.parse("${at}T12:00:00+09:00[Asia/Seoul]"),
        amount = BigDecimal(amount),
        currency = currency,
        amountKrw = krw?.let { BigDecimal(it) },
        fxRate = null,
        merchant = "가게",
        paymentMethod = null,
        installmentMonths = 0,
        canceledAt = if (canceled) ZonedDateTime.parse("${at}T13:00:00+09:00[Asia/Seoul]") else null,
        rawMessageId = null,
        questionStatus = null,
        answer = null,
        source = LedgerTransactionSource.MANUAL,
        category = null,
        items = emptyList(),
        tags = emptyList(),
    )

    private fun cell(calendar: LedgerCalendar, date: String) = calendar.weeks.flatten().single { it.date == date }

    @Test
    fun `칸마다 그 날 쓴 돈을 쓰고, 취소 · 환산 전 외화는 합계에서 뺀다`() {
        val calendar = LedgerCalendar.of(
            november,
            listOf(
                paid("2026-11-29", "21000"),
                paid("2026-11-29", "3500.4"),
                paid("2026-11-29", "5000", canceled = true),
                paid("2026-11-29", null),
                paid("2026-11-03", "5000", canceled = true),
            ),
            today,
        )

        assertThat(calendar.weeks).hasSize(5).allSatisfy { assertThat(it).hasSize(7) }
        assertThat(cell(calendar, "2026-11-29")).extracting("amount", "count", "linked", "weekday", "anchor").containsExactly("24,500", 4, true, "sun", "d-2026-11-29")
        assertThat(cell(calendar, "2026-11-03")).extracting("amount", "linked").containsExactly(null, true)
        assertThat(cell(calendar, "2026-11-04")).extracting("amount", "linked").containsExactly(null, false)
        assertThat(cell(calendar, "2026-11-30").today).isTrue()
        assertThat(cell(calendar, "2026-12-05")).extracting("inMonth", "linked", "weekday").containsExactly(false, false, "sat")
    }

    @Test
    fun `환급이 있는 날은 쓴 돈에서 빼고, 남는 돈이 0 이하여도 칸을 비우지 않는다`() {
        val calendar = LedgerCalendar.of(
            november,
            listOf(
                paid("2026-11-10", "5000"),
                paid("2026-11-10", "-3000").copy(refund = true),
                paid("2026-11-11", "3000"),
                paid("2026-11-11", "-3000").copy(refund = true),
                paid("2026-11-12", "-39840").copy(refund = true),
                paid("2026-11-13", "-3000", canceled = true).copy(refund = true),
                paid("2026-11-14", "-3000"),
            ),
            today,
        )

        val cells = listOf("10", "11", "12", "13", "14").map { cell(calendar, "2026-11-$it") }
        assertThat(cells.map { it.amount }).containsExactly("2,000", "0", "+39,840", null, null)
        assertThat(cells.map { it.refund }).containsExactly(false, false, true, false, false)
    }

    @Test
    fun `100만 원부터는 만 원 단위로 줄인다`() {
        assertThat(LedgerCalendar.cellAmount(999_999)).isEqualTo("999,999")
        assertThat(LedgerCalendar.cellAmount(1_234_567)).isEqualTo("123만")
        assertThat(LedgerCalendar.cellAmount(12_345_678)).isEqualTo("1,234만")
    }

    @Test
    fun `처음 목록과 더 보기에 나뉜 날은 달력에서 갈 자리를 앞쪽에만 둔다`() {
        val rows = listOf(paid("2026-11-29", "1000"), paid("2026-11-28", "2000")).map { LedgerRow.of(it) }

        val more = DayGroup.of(rows, linkedBefore = "2026-11-29")

        assertThat(more.map { it.date to it.anchor }).containsExactly("2026-11-29" to null, "2026-11-28" to "d-2026-11-28")
        assertThat(rows.map { it.krwValue }).containsExactly(1000L, 2000L)
    }
}
