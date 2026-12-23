package com.nokchax.toy.web.web

import com.nokchax.toy.common.function.won
import com.nokchax.toy.common.ledger.summary.MonthBreakdown
import java.math.BigDecimal
import java.time.YearMonth

data class MonthRow(val label: String, val month: String, val amount: String, val widthStyle: String, val current: Boolean) {
    companion object {
        fun of(totals: List<MonthBreakdown>, selected: YearMonth): List<MonthRow> {
            val largest = totals.maxOfOrNull { it.total.amount } ?: BigDecimal.ZERO
            return totals.asReversed().map { row(it, largest, selected) }
        }

        private fun row(breakdown: MonthBreakdown, largest: BigDecimal, selected: YearMonth): MonthRow {
            val amount = breakdown.total.amount
            return MonthRow(
                label = "${breakdown.month.monthValue}월",
                month = breakdown.month.toString(),
                amount = amount.won(),
                widthStyle = widthStyle(amount.max(BigDecimal.ZERO).shareOf(largest)),
                current = breakdown.month == selected,
            )
        }
    }
}
