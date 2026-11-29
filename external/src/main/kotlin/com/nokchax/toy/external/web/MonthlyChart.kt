package com.nokchax.toy.external.web

import com.nokchax.toy.common.ledger.MonthTotal
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth

/** 월별 합계 막대 그래프 좌표 (서버에서 SVG, JS 없음). 고른 달은 강조한다 */
data class MonthlyChart(
    val bars: List<MonthBar>,
    val baseline: Double,
) {
    val left = PAD
    val right = WIDTH - PAD
    val viewBox = "0 0 $WIDTH $HEIGHT"
    val labelY = HEIGHT - 8.0

    companion object {
        private const val WIDTH = 720
        private const val HEIGHT = 220
        private const val PAD = 16
        private const val TOP = 28
        private const val BOTTOM_PAD = 28

        fun of(totals: List<MonthTotal>, selected: YearMonth): MonthlyChart {
            val bottom = (HEIGHT - BOTTOM_PAD).toDouble()
            val max = totals.maxOfOrNull { it.total.amount }?.takeIf { it.signum() > 0 } ?: BigDecimal.ONE
            val slot = (WIDTH - PAD * 2).toDouble() / totals.size.coerceAtLeast(1)
            val barWidth = slot * 0.6
            val bars = totals.mapIndexed { i, t ->
                val amount = t.total.amount.max(BigDecimal.ZERO)
                val height = amount.toDouble() / max.toDouble() * (bottom - TOP)
                val x = PAD + slot * i + (slot - barWidth) / 2
                MonthBar(
                    month = t.month,
                    x = x.round(),
                    y = (bottom - height).round(),
                    width = barWidth.round(),
                    height = height.round(),
                    center = (x + barWidth / 2).round(),
                    label = "${t.month.monthValue}월",
                    amountLabel = compact(t.total.amount),
                    title = "${t.month} · ${t.total.amount.number()}원 · ${t.total.count}건",
                    selected = t.month == selected,
                )
            }
            return MonthlyChart(bars, bottom)
        }

        /** 1,234,000 → 123만, 45,000 → 4.5만, 9,000 → 9,000 */
        fun compact(amount: BigDecimal): String {
            val scale = when {
                amount.abs() >= MILLION -> 0
                amount.abs() >= TEN_THOUSAND -> 1
                else -> return amount.number()
            }
            return "${amount.divide(TEN_THOUSAND, scale, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()}만"
        }

        private val TEN_THOUSAND = BigDecimal(10_000)
        private val MILLION = BigDecimal(1_000_000)

        private fun Double.round() = Math.round(this * 10) / 10.0
    }
}

data class MonthBar(
    val month: YearMonth,
    val x: Double,
    val y: Double,
    val width: Double,
    val height: Double,
    val center: Double,
    val label: String,
    val amountLabel: String,
    val title: String,
    val selected: Boolean,
)
