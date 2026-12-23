package com.nokchax.toy.web.web

import com.nokchax.toy.common.function.number
import com.nokchax.toy.crawl.service.ValueView
import java.math.BigDecimal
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
    val width = ChartScale.WIDTH
    val height = ChartScale.HEIGHT
    val left = ChartScale.LEFT
    val right = ChartScale.RIGHT
    val viewBox = "0 0 $width $height"

    val latestLabel = latest.value?.number() ?: latest.rawText
    val minLabel = min.value.numberOrDash()
    val maxLabel = max.value.numberOrDash()

    companion object {
        fun of(values: List<ValueView>, now: ZonedDateTime): ValueChart? {
            val numbers = values.filter { it.value != null }
            if (numbers.isEmpty()) return null

            val min = numbers.minBy { it.number }
            val max = numbers.maxBy { it.number }
            val start = values.first().observedAt
            val end = maxOf(now, values.last().observedAt)
            val scale = ChartScale(start, end, low = min.number.toDouble(), high = max.number.toDouble())
            return ValueChart(
                segments = segments(values, scale),
                points = points(numbers, scale),
                yTicks = yTicks(scale),
                xTicks = xTicks(start, scale),
                latest = values.last(),
                min = min,
                max = max,
                count = values.size,
            )
        }

        /** 숫자가 이어진 구간마다 선 하나. 숫자가 아닌 값(품절 등)을 만나면 그 시각에서 끊는다 */
        private fun segments(values: List<ValueView>, scale: ChartScale): List<String> {
            val segments = mutableListOf<String>()
            val connected = mutableListOf<ValueView>()

            fun cutAt(time: ZonedDateTime) {
                if (connected.isEmpty()) return
                segments.add(stepPath(connected, time, scale))
                connected.clear()
            }

            for (value in values) {
                if (value.value != null) connected.add(value) else cutAt(value.observedAt)
            }
            cutAt(scale.end)
            return segments
        }

        private fun stepPath(numbers: List<ValueView>, until: ZonedDateTime, scale: ChartScale): String {
            val first = numbers.first()
            val steps = numbers.drop(1).joinToString("") { " H${scale.x(it.observedAt)} V${scale.y(it.number)}" }
            return "M${scale.x(first.observedAt)} ${scale.y(first.number)}$steps H${scale.x(until)}"
        }

        private fun points(numbers: List<ValueView>, scale: ChartScale): List<ChartPoint> {
            if (numbers.size > MAX_POINTS) return emptyList()
            return numbers.map { ChartPoint(scale.x(it.observedAt), scale.y(it.number), "${it.observedAt.format(POINT_TIME)} · ${it.value.numberOrDash()}") }
        }

        private fun yTicks(scale: ChartScale): List<ChartTick> = scale.tickValues
            .map { BigDecimal(it) }
            .map { ChartTick(scale.y(it), it.number(), "end") }

        private fun xTicks(start: ZonedDateTime, scale: ChartScale): List<ChartTick> {
            val format = if (scale.shortPeriod) AXIS_TIME else AXIS_DAY
            fun tick(time: ZonedDateTime, textAnchor: String) = ChartTick(scale.x(time), time.format(format), textAnchor)
            return listOf(tick(start, "start"), tick(scale.middle, "middle"), tick(scale.end, "end"))
        }

        /** 숫자로 읽힌 값에만 쓴다 */
        private val ValueView.number: BigDecimal get() = value!!

        private const val MAX_POINTS = 200
        private val POINT_TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm")
        private val AXIS_DAY = DateTimeFormatter.ofPattern("MM-dd")
        private val AXIS_TIME = DateTimeFormatter.ofPattern("HH:mm")
    }
}

data class ChartPoint(val x: Double, val y: Double, val label: String)

data class ChartTick(val position: Double, val label: String, val textAnchor: String)
