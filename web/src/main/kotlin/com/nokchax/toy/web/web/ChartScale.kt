package com.nokchax.toy.web.web

import java.math.BigDecimal
import java.time.Duration
import java.time.ZonedDateTime
import kotlin.math.abs

/** 시각과 값을 그래프 안의 자리로 바꾼다 */
class ChartScale(
    private val start: ZonedDateTime,
    val end: ZonedDateTime,
    private val low: Double,
    private val high: Double,
) {
    private val period = Duration.between(start, end)
    private val span = period.toMillis().coerceAtLeast(1).toDouble()

    /** 위아래 여백. 값이 모두 같으면 그 값이 가운데 오게 한다 */
    private val pad = if (high > low) (high - low) * 0.1 else maxOf(abs(high) * 0.01, 1.0)

    val shortPeriod: Boolean = period < Duration.ofDays(2)
    val middle: ZonedDateTime = start.plus(period.dividedBy(2))
    val tickValues: List<Double> = if (high > low) listOf(low, (low + high) / 2, high) else listOf(low)

    fun x(time: ZonedDateTime): Double = round(LEFT + Duration.between(start, time).toMillis() / span * (RIGHT - LEFT))

    fun y(value: BigDecimal): Double = round(BOTTOM - (value.toDouble() - (low - pad)) / (high - low + pad * 2) * (BOTTOM - TOP))

    private fun round(position: Double) = Math.round(position * 10) / 10.0

    companion object {
        const val WIDTH = 720
        const val HEIGHT = 240
        const val LEFT = 84
        const val RIGHT = WIDTH - 16
        private const val TOP = 16
        private const val BOTTOM = HEIGHT - 32.0
    }
}
