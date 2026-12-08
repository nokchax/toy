package com.nokchax.toy.external.web

import com.nokchax.toy.crawl.service.ValueView
import java.math.BigDecimal
import java.text.DecimalFormat
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

data class ValueChart(
    val segments: List<String>,
    val points: List<ChartPoint>,
    val yTicks: List<ChartTick>,
    val xTicks: List<ChartTick>,
    val latest: ValueView,
    val min: ValueView,
    val max: ValueView,
    val count: Int,
) {
    val width = WIDTH
    val height = HEIGHT
    val left = LEFT
    val right = WIDTH - RIGHT_PAD
    val viewBox = "0 0 $WIDTH $HEIGHT"

    val latestLabel = latest.value?.number() ?: latest.rawText
    val minLabel = min.value.number()
    val maxLabel = max.value.number()

    companion object {
        private const val WIDTH = 720
        private const val HEIGHT = 240
        private const val LEFT = 84
        private const val RIGHT_PAD = 16
        private const val TOP = 16
        private const val BOTTOM_PAD = 32

        private const val MAX_POINTS = 200

        private val POINT_TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm")
        private val AXIS_DAY = DateTimeFormatter.ofPattern("MM-dd")
        private val AXIS_TIME = DateTimeFormatter.ofPattern("HH:mm")

        fun of(values: List<ValueView>, now: ZonedDateTime): ValueChart? {
            val numbers = values.filter { it.value != null }
            if (numbers.isEmpty()) return null

            val start = values.first().observedAt
            val end = maxOf(now, values.last().observedAt)
            val span = Duration.between(start, end).toMillis().coerceAtLeast(1).toDouble()
            val x = { time: ZonedDateTime -> LEFT + Duration.between(start, time).toMillis() / span * (WIDTH - RIGHT_PAD - LEFT) }

            val low = numbers.minOf { it.value!! }.toDouble()
            val high = numbers.maxOf { it.value!! }.toDouble()
            val pad = if (high > low) (high - low) * 0.1 else maxOf(kotlin.math.abs(high) * 0.01, 1.0)
            val bottom = (HEIGHT - BOTTOM_PAD).toDouble()
            val y = { value: BigDecimal -> bottom - (value.toDouble() - (low - pad)) / (high - low + pad * 2) * (bottom - TOP) }

            val segments = mutableListOf<String>()
            var path = StringBuilder()
            for (v in values) {
                if (v.value == null) {
                    if (path.isNotEmpty()) segments.add(path.append(" H${x(v.observedAt).round()}").toString())
                    path = StringBuilder()
                    continue
                }
                val px = x(v.observedAt).round()
                val py = y(v.value!!).round()
                if (path.isEmpty()) path.append("M$px $py") else path.append(" H$px V$py")
            }
            if (path.isNotEmpty()) segments.add(path.append(" H${x(end).round()}").toString())

            val points = if (numbers.size > MAX_POINTS) {
                emptyList()
            } else {
                numbers.map { ChartPoint(x(it.observedAt).round(), y(it.value!!).round(), "${it.observedAt.format(POINT_TIME)} · ${it.value.number()}") }
            }

            val yValues = if (high > low) listOf(low, (low + high) / 2, high) else listOf(low)
            val yTicks = yValues.map { ChartTick(y(BigDecimal(it)).round(), BigDecimal(it).number(), "end") }

            val axis = if (Duration.between(start, end) < Duration.ofDays(2)) AXIS_TIME else AXIS_DAY
            val middle = start.plus(Duration.between(start, end).dividedBy(2))
            val xTicks = listOf(
                ChartTick(x(start).round(), start.format(axis), "start"),
                ChartTick(x(middle).round(), middle.format(axis), "middle"),
                ChartTick(x(end).round(), end.format(axis), "end"),
            )

            return ValueChart(
                segments = segments,
                points = points,
                yTicks = yTicks,
                xTicks = xTicks,
                latest = values.last(),
                min = numbers.minBy { it.value!! },
                max = numbers.maxBy { it.value!! },
                count = values.size,
            )
        }

        private fun Double.round() = Math.round(this * 10) / 10.0
    }
}

data class ChartPoint(val x: Double, val y: Double, val label: String)

data class ValueRow(val observedAt: ZonedDateTime, val label: String, val rawText: String) {
    companion object {
        fun of(value: ValueView) = ValueRow(value.observedAt, value.value?.number() ?: "-", value.rawText)
    }
}

data class ChartTick(val position: Double, val label: String, val textAnchor: String)

fun BigDecimal?.number(): String = this?.let { DecimalFormat("#,##0.##").format(it) } ?: "-"

fun BigDecimal.won(): String = "${number()}원"
