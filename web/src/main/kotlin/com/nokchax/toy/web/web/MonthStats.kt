package com.nokchax.toy.web.web

import com.nokchax.toy.common.function.won
import com.nokchax.toy.common.ledger.summary.MonthReport
import java.math.BigDecimal
import kotlin.math.roundToInt

data class MonthStats(
    val total: String,
    val count: Int,
    val dailyAverage: String,
    val previous: String,
    val change: String?,
    val up: Boolean,
    val unconverted: Int,
) {
    companion object {
        fun of(report: MonthReport): MonthStats {
            val previous = report.previous.amount
            val difference = report.total.amount - previous
            return MonthStats(
                total = report.total.amount.won(),
                count = report.total.count,
                dailyAverage = report.dailyAverage.won(),
                previous = previous.won(),
                change = changeText(difference, previous),
                up = difference.signum() > 0,
                unconverted = report.total.unconverted,
            )
        }

        private fun changeText(difference: BigDecimal, previous: BigDecimal): String? {
            if (previous.signum() <= 0) return null
            val amount = difference.abs()
            val percent = (amount.toDouble() / previous.toDouble() * 100).roundToInt()
            return when (difference.signum()) {
                1 -> "${amount.won()} 더 썼어요 (▲$percent%)"
                -1 -> "${amount.won()} 덜 썼어요 (▼$percent%)"
                else -> "똑같이 썼어요"
            }
        }
    }
}
