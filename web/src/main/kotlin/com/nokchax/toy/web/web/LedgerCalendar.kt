package com.nokchax.toy.web.web

import com.nokchax.toy.common.ledger.query.TransactionView
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.time.LocalDate
import java.time.YearMonth

data class LedgerCalendar(val weekdays: List<String>, val weeks: List<List<LedgerDayCell>>) {
    companion object {
        fun of(month: YearMonth, transactions: List<TransactionView>, today: LocalDate): LedgerCalendar {
            val byDay = transactions.groupBy { it.paidAt.toLocalDate() }
            val cells = CalendarMonth.gridDays(month).map { day ->
                val inMonth = YearMonth.from(day) == month
                val list = if (inMonth) byDay[day].orEmpty() else emptyList()
                val counted = list.filter { it.canceledAt == null && it.amountKrw != null }
                val spent = counted.fold(BigDecimal.ZERO) { sum, t -> sum + t.amountKrw!! }.setScale(0, RoundingMode.HALF_UP).toLong()
                val refunded = counted.any { it.refund }
                LedgerDayCell(
                    day = day.dayOfMonth,
                    date = day.toString(),
                    inMonth = inMonth,
                    today = day == today,
                    weekday = CalendarMonth.weekday(day),
                    count = list.size,
                    amount = when {
                        spent > 0 -> cellAmount(spent)
                        !refunded -> null
                        spent < 0 -> "+${cellAmount(-spent)}"
                        else -> cellAmount(0)
                    },
                    refund = refunded && spent < 0,
                )
            }
            return LedgerCalendar(CalendarMonth.WEEKDAYS, cells.chunked(7))
        }

        private const val MAN = 10_000L

        fun cellAmount(won: Long): String = if (won >= 100 * MAN) "${DecimalFormat("#,##0").format(won / MAN)}만" else DecimalFormat("#,##0").format(won)
    }
}

data class LedgerDayCell(
    val day: Int,
    val date: String,
    val inMonth: Boolean,
    val today: Boolean,
    val weekday: String,
    val count: Int,
    val amount: String?,
    val refund: Boolean,
) {
    val anchor: String get() = "d-$date"

    val linked: Boolean get() = inMonth && count > 0
}
