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
            val cells = CalendarGrid.days(month).map { day ->
                val inMonth = YearMonth.from(day) == month
                LedgerDayCell(
                    day = day.dayOfMonth,
                    date = day.toString(),
                    inMonth = inMonth,
                    today = day == today,
                    weekday = CalendarGrid.weekdayClass(day),
                    count = if (inMonth) byDay[day].orEmpty().size else 0,
                    amount = if (inMonth) spentText(byDay[day].orEmpty()) else null,
                )
            }
            return LedgerCalendar(CalendarGrid.WEEKDAYS, cells.chunked(CalendarGrid.DAYS_PER_WEEK))
        }

        fun cellAmount(won: Long): String {
            val format = DecimalFormat("#,##0")
            if (won < SHORTEN_FROM) return format.format(won)
            return "${format.format(won / MAN)}만"
        }

        private fun spentText(transactions: List<TransactionView>): String? {
            val spent = transactions.filter { it.canceledAt == null }.mapNotNull { it.amountKrw }.fold(BigDecimal.ZERO, BigDecimal::add)
            return spent.setScale(0, RoundingMode.HALF_UP).toLong().takeIf { it > 0 }?.let { cellAmount(it) }
        }

        private const val MAN = 10_000L
        private const val SHORTEN_FROM = 100 * MAN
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
) {
    val anchor: String get() = "d-$date"

    val linked: Boolean get() = inMonth && count > 0
}
