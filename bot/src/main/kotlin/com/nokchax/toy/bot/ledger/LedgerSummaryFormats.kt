package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.ledger.LedgerFormats.money
import com.nokchax.toy.common.ledger.summary.CategoryShare
import com.nokchax.toy.common.ledger.summary.MonthReport
import com.nokchax.toy.common.ledger.summary.Overview
import com.nokchax.toy.common.ledger.summary.Total
import java.math.BigDecimal
import kotlin.math.roundToInt

object LedgerSummaryFormats {
    private const val BAR_WIDTH = 10

    private fun BigDecimal.won() = money("KRW")

    private fun Total.line() = "${amount.won()} (${count}건)"

    fun headline(o: Overview): String = "📊 오늘 ${o.today.amount.won()} · 이번 주 ${o.week.amount.won()} · 이번 달 ${o.month.amount.won()}"

    fun overview(o: Overview): String = buildString {
        append("📊 가계부 요약")
        append("\n오늘 ${o.today.line()}")
        append("\n이번 주 ${o.week.line()}")
        append("\n이번 달 ${o.month.line()}")
        append("\n지난달 같은 기간 ${o.previousMonthSoFar.amount.won()}${compare(o.month.amount, o.previousMonthSoFar.amount)}")
        append(categories("이번 달 분류별", o.categories))
        unconverted(o.month.unconverted)
        append("\n\n달 결산은 /lg month (지난달: /lg month last)")
    }

    fun monthReport(r: MonthReport): String = buildString {
        append("📅 ${r.month.year}년 ${r.month.monthValue}월 결산")
        if (r.total.count == 0) {
            append("\n결제가 없다옹")
            return@buildString
        }
        append("\n합계 ${r.total.line()} · 하루 평균 ${r.dailyAverage.won()}")
        val prev = r.month.minusMonths(1)
        append("\n${prev.monthValue}월 ${r.previous.amount.won()}${compare(r.total.amount, r.previous.amount)}")
        append(categories("분류별", r.categories))
        if (r.topMerchants.isNotEmpty()) {
            append("\n\n많이 쓴 곳")
            r.topMerchants.forEachIndexed { i, m -> append("\n${i + 1}. ${m.merchant} ${m.amount.won()} (${m.count}건)") }
        }
        unconverted(r.total.unconverted)
    }

    private fun compare(current: BigDecimal, previous: BigDecimal): String {
        if (previous.signum() <= 0) return ""
        val diff = current - previous
        val percent = (diff.toDouble() / previous.toDouble() * 100).roundToInt()
        return when {
            diff.signum() > 0 -> " → +$percent% (${diff.won()} 더)"
            diff.signum() < 0 -> " → $percent% (${diff.negate().won()} 덜)"
            else -> " → 같다옹"
        }
    }

    fun categories(title: String, shares: List<CategoryShare>): String = buildString {
        if (shares.isEmpty()) return@buildString
        append("\n\n$title")
        shares.forEach { share ->
            val percent = (share.ratio * 100).roundToInt()
            val bar = "█".repeat((share.ratio * BAR_WIDTH).roundToInt().coerceIn(0, BAR_WIDTH))
            val refunded = if (share.refunded.signum() > 0) " (환급 ${share.refunded.won()} 뺌)" else ""
            append("\n${share.major} ${share.amount.won()}$refunded $percent% $bar".trimEnd())
            if (share.minors.isNotEmpty()) append("\n  ${share.minors.joinToString(" · ") { "${it.minor} ${it.amount.won()}" }}")
        }
    }

    private fun StringBuilder.unconverted(count: Int) {
        if (count > 0) append("\n\n환산 전 외화 결제 ${count}건은 합계에서 빠졌다옹")
    }
}
