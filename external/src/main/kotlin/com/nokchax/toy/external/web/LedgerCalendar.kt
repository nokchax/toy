package com.nokchax.toy.external.web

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
                val spent = list.filter { it.canceledAt == null }.mapNotNull { it.amountKrw }.fold(BigDecimal.ZERO, BigDecimal::add)
                LedgerDayCell(
                    day = day.dayOfMonth,
                    date = day.toString(),
                    inMonth = inMonth,
                    today = day == today,
                    weekday = CalendarMonth.weekday(day),
                    count = list.size,
                    amount = spent.setScale(0, RoundingMode.HALF_UP).toLong().takeIf { it > 0 }?.let { cellAmount(it) },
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
) {
    val anchor: String get() = "d-$date"

    val linked: Boolean get() = inMonth && count > 0
}
