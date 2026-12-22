package com.nokchax.toy.web.web

import com.nokchax.toy.crawl.service.ValueView
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.ZonedDateTime

class ValueChartTest {
    private val start = ZonedDateTime.parse("2026-12-01T09:00:00+09:00[Asia/Seoul]")

    private fun value(day: Long, number: String?) = ValueView(start.plusDays(day), number?.let { BigDecimal(it) }, number ?: "품절")

    @Test
    fun `숫자가 없으면 그래프가 없다`() {
        assertThat(ValueChart.of(emptyList(), start)).isNull()
        assertThat(ValueChart.of(listOf(value(0, null)), start)).isNull()
    }

    @Test
    fun `숫자가 끊기면 선도 끊고, 마지막 값은 지금까지 잇는다`() {
        val chart = ValueChart.of(listOf(value(0, "100"), value(2, null), value(5, "200"), value(8, "200")), start.plusDays(10))!!

        assertThat(chart.segments).containsExactly("M84.0 192.0 H208.0", "M394.0 32.0 H580.0 V32.0 H704.0")
        assertThat(chart.points).containsExactly(
            ChartPoint(84.0, 192.0, "12-01 09:00 · 100"),
            ChartPoint(394.0, 32.0, "12-06 09:00 · 200"),
            ChartPoint(580.0, 32.0, "12-09 09:00 · 200"),
        )
        assertThat(chart.yTicks).containsExactly(ChartTick(192.0, "100", "end"), ChartTick(112.0, "150", "end"), ChartTick(32.0, "200", "end"))
        assertThat(chart.xTicks).containsExactly(ChartTick(84.0, "12-01", "start"), ChartTick(394.0, "12-06", "middle"), ChartTick(704.0, "12-11", "end"))
        assertThat(chart).extracting("latestLabel", "minLabel", "maxLabel", "count").containsExactly("200", "100", "200", 4)
        assertThat(chart).extracting("width", "height", "left", "right", "viewBox").containsExactly(720, 240, 84, 704, "0 0 720 240")
    }

    @Test
    fun `앞뒤와 잇따른 빈 값은 선을 만들지 않고, 마지막이 빈 값이면 원문을 지금 값으로 보인다`() {
        val chart = ValueChart.of(listOf(value(0, null), value(1, null), value(5, "100"), value(8, null), value(10, null)), start.plusDays(10))!!

        assertThat(chart.segments).containsExactly("M394.0 112.0 H580.0")
        assertThat(chart.latestLabel).isEqualTo("품절")
    }

    @Test
    fun `값이 모두 같으면 눈금 하나를 가운데 두고, 이틀이 안 되면 시각으로 적는다`() {
        val chart = ValueChart.of(listOf(value(0, "100"), value(1, "100")), start.plusDays(1))!!

        assertThat(chart.yTicks).containsExactly(ChartTick(112.0, "100", "end"))
        assertThat(chart.xTicks.map { it.label }).containsExactly("09:00", "21:00", "09:00")
    }

    @Test
    fun `점이 200개를 넘으면 점은 그리지 않는다`() {
        assertThat(ValueChart.of((0L until 200).map { value(it, "$it") }, start)!!.points).hasSize(200)
        assertThat(ValueChart.of((0L..200).map { value(it, "$it") }, start)!!.points).isEmpty()
    }
}
