package com.nokchax.toy.web.web

import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.ledger.item.ItemView
import com.nokchax.toy.common.ledger.query.TransactionView
import com.nokchax.toy.common.ledger.summary.CategoryShare
import com.nokchax.toy.common.ledger.summary.LedgerSummaryService
import com.nokchax.toy.common.ledger.summary.LedgerSummaryService.Companion.positiveSum
import com.nokchax.toy.common.ledger.summary.LedgerSummaryService.Companion.ratio
import com.nokchax.toy.common.ledger.summary.MinorShare
import com.nokchax.toy.common.ledger.summary.MonthBreakdown
import com.nokchax.toy.common.ledger.summary.MonthReport
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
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
        fun of(r: MonthReport): MonthStats {
            val prev = r.previous.amount
            val diff = r.total.amount - prev
            val percent = if (prev.signum() > 0) (diff.abs().toDouble() / prev.toDouble() * 100).roundToInt() else 0
            val change = when {
                prev.signum() <= 0 -> null
                diff.signum() > 0 -> "${diff.won()} 더 썼어요 (▲$percent%)"
                diff.signum() < 0 -> "${diff.abs().won()} 덜 썼어요 (▼$percent%)"
                else -> "똑같이 썼어요"
            }
            return MonthStats(
                total = r.total.amount.won(),
                count = r.total.count,
                dailyAverage = r.dailyAverage.won(),
                previous = prev.won(),
                change = change,
                up = diff.signum() > 0,
                unconverted = r.total.unconverted,
            )
        }
    }
}

data class ShareRow(
    val major: String,
    val minors: String,
    val amount: String,
    val percent: Int,
    val widthStyle: String,
    val colorClass: String,
    val refunded: String?,
) {
    companion object {
        private const val SHOWN = 4

        fun top(shares: List<CategoryShare>): List<ShareRow> {
            val shown = shares.take(SHOWN).mapIndexed { i, s -> row(s.major, s.minors.joinToString(" · ") { it.minor }, s.amount, s.ratio, s.refunded, i) }
            val rest = shares.drop(SHOWN)
            if (rest.isEmpty()) return shown
            return shown + row("그 외", rest.joinToString(" · ") { it.major }, rest.sumOf { it.amount }, rest.sumOf { it.ratio }, rest.sumOf { it.refunded }, SHOWN)
        }

        fun whole(transactions: List<TransactionView>): BigDecimal {
            val (tagged, untagged) = counted(transactions).partition { it.tags.isNotEmpty() }
            return (untagged.groupBy { it.major }.values.map { it.krwSum() } + tagged.krwSum()).positiveSum()
        }

        fun untagged(transactions: List<TransactionView>, whole: BigDecimal): List<ShareRow> {
            val rows = counted(transactions).filter { it.tags.isEmpty() }
            val shares = rows.groupBy { it.major }
                .map { (major, list) ->
                    CategoryShare(
                        major = major,
                        amount = list.krwSum(),
                        ratio = ratio(list.krwSum(), whole),
                        minors = list.filter { it.category?.minor != null }.groupBy { it.category!!.minor!! }
                            .map { (minor, minorRows) -> MinorShare(minor, minorRows.krwSum()) }
                            .sortedByDescending { it.amount },
                        refunded = list.refunded(),
                    )
                }
                .filter { it.amount.signum() > 0 || it.refunded.signum() > 0 }
                .sortedByDescending { it.amount }
            return top(shares)
        }

        private fun row(major: String, minors: String, amount: BigDecimal, ratio: Double, refunded: BigDecimal, index: Int): ShareRow {
            val percent = (ratio * 100).roundToInt()
            return ShareRow(major, minors, amount.won(), percent, "width: ${(ratio * 100).coerceIn(0.0, 100.0)}%", "c${index + 1}", refunded.takeIf { it.signum() > 0 }?.won())
        }
    }
}

private fun counted(transactions: List<TransactionView>) = transactions.filter { it.canceledAt == null && it.amountKrw != null }

private fun List<TransactionView>.krwSum() = fold(BigDecimal.ZERO) { a, t -> a + t.amountKrw!! }

private val TransactionView.major get() = category?.major ?: LedgerSummaryService.UNCATEGORIZED

private fun List<TransactionView>.refunded() = filter { it.refund }.krwSum().negate()

private fun BigDecimal.wholeWon() = setScale(0, RoundingMode.HALF_UP).toLong()

data class TagRow(
    val name: String,
    val count: Int,
    val amount: String,
    val percent: Int,
    val widthStyle: String,
    val anchor: String,
) {
    companion object {
        fun stackStyle(transactions: List<TransactionView>, whole: BigDecimal): String? {
            val tagged = counted(transactions).filter { it.tags.isNotEmpty() }
            if (tagged.isEmpty() || whole.signum() <= 0) return null
            return "width: ${ratio(tagged.krwSum(), whole) * 100}%"
        }

        fun of(transactions: List<TransactionView>, whole: BigDecimal): List<TagRow> = counted(transactions).flatMap { t -> t.tags.distinct().map { it to t.amountKrw!! } }
            .groupBy({ it.first }, { it.second })
            .map { (name, amounts) -> Triple(name, amounts.size, amounts.fold(BigDecimal.ZERO, BigDecimal::add)) }
            .sortedWith(compareByDescending<Triple<String, Int, BigDecimal>> { it.third }.thenBy { it.first })
            .map { (name, count, amount) ->
                val ratio = ratio(amount, whole)
                TagRow(name, count, amount.won(), (ratio * 100).roundToInt(), "width: ${ratio * 100}%", "t-$name")
            }
    }
}

data class DayGroup(val label: String, val date: String, val anchor: String?, val rows: List<LedgerRow>) {
    companion object {
        fun of(rows: List<LedgerRow>, linkedBefore: String? = null): List<DayGroup> = rows.groupBy { it.paidAt.toLocalDate() }.map { (date, list) ->
            val label = "${date.monthValue}월 ${date.dayOfMonth}일 ${date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.KOREAN)}"
            DayGroup(label, date.toString(), "d-$date".takeIf { date.toString() != linkedBefore }, list)
        }
    }
}

data class LedgerRow(
    val paidAt: ZonedDateTime,
    val time: String,
    val merchant: String,
    val initial: String,
    val what: String,
    val title: String,
    val sub: String,
    val category: String?,
    val tags: List<String>,
    val amount: String,
    val krw: String?,
    val paymentMethod: String,
    val canceled: Boolean,
    val categoryKey: String,
    val statsKey: String?,
    val krwValue: Long?,
    val refund: Boolean,
) {
    companion object {
        private val TIME = DateTimeFormatter.ofPattern("HH:mm")

        fun of(t: TransactionView): LedgerRow {
            val merchant = t.merchant ?: "(가맹점 모름)"
            val waiting = t.questionStatus == LedgerQuestionStatus.WAITING || t.questionStatus == LedgerQuestionStatus.ASKED
            val itemText = t.items.takeIf { it.isNotEmpty() }?.let { items(it) }
            val what = itemText ?: if (waiting) "답 기다리는 중" else t.answer
            val bought = itemText ?: t.answer?.takeIf { !waiting && it.isNotBlank() }
            val shownWhat = what?.takeIf { it.isNotBlank() } ?: t.paymentMethod ?: ""
            val key = StatsData.key(t.major, t.category?.minor)
            val sign = if (t.refund) "+" else ""
            val amount = if (t.refund) t.amount.negate() else t.amount
            val krw = if (t.refund) t.amountKrw?.negate() else t.amountKrw
            return LedgerRow(
                paidAt = t.paidAt,
                time = t.paidAt.format(TIME),
                merchant = merchant,
                initial = merchant.trim().take(1).ifEmpty { "?" },
                what = shownWhat,
                title = bought ?: merchant,
                sub = if (bought != null) merchant else shownWhat,
                category = t.category?.let { it.minor ?: it.major },
                tags = t.tags,
                amount = sign + if (t.currency == "KRW") amount.won() else "${amount.number()} ${t.currency}",
                krw = krw?.takeIf { t.currency != "KRW" }?.let { "≈$sign${it.won()}" },
                paymentMethod = t.paymentMethod ?: "",
                canceled = t.canceledAt != null,
                categoryKey = key,
                statsKey = key.takeIf { t.canceledAt == null },
                krwValue = t.amountKrw?.takeIf { t.canceledAt == null }?.wholeWon(),
                refund = t.refund,
            )
        }

        private fun items(items: List<ItemView>): String {
            val merged = items.groupBy { it.name }.map { (name, same) -> name to same.sumOf { it.quantity } }
            val shown = merged.take(SHOWN_ITEMS).joinToString(", ") { (name, quantity) -> if (quantity > 1) "$name ×$quantity" else name }
            val rest = merged.size - SHOWN_ITEMS
            return if (rest > 0) "$shown 외 ${rest}개" else shown
        }

        private const val SHOWN_ITEMS = 2
    }
}

data class MonthRow(val label: String, val month: String, val amount: String, val widthStyle: String, val current: Boolean) {
    companion object {
        fun of(totals: List<MonthBreakdown>, selected: YearMonth): List<MonthRow> {
            val max = totals.maxOfOrNull { it.total.amount }?.takeIf { it.signum() > 0 } ?: BigDecimal.ONE
            return totals.asReversed().map {
                val ratio = (it.total.amount.max(BigDecimal.ZERO).toDouble() / max.toDouble() * 100).coerceIn(0.0, 100.0)
                MonthRow("${it.month.monthValue}월", it.month.toString(), it.total.amount.won(), "width: $ratio%", it.month == selected)
            }
        }
    }
}

data class StatsData(val days: Int, val months: List<StatsMonth>) {
    data class StatsMonth(val label: String, val count: Int, val unconverted: Int, val groups: List<StatsGroup>)

    data class StatsGroup(val key: String, val major: String, val minor: String?, val amount: Long, val count: Int, val tagged: Long = 0, val refunded: Long = 0)

    companion object {
        fun key(major: String, minor: String?) = "$major>${minor ?: ""}"

        fun refunded(transactions: List<TransactionView>): Map<String, Long> = counted(transactions).filter { it.tags.isEmpty() && it.refund }
            .groupBy { key(it.major, it.category?.minor) }
            .mapValues { (_, list) -> list.refunded().wholeWon() }

        fun tagged(transactions: List<TransactionView>): Map<String, Long> = counted(transactions).filter { it.tags.isNotEmpty() }
            .groupBy { key(it.major, it.category?.minor) }
            .mapValues { (_, list) -> list.krwSum().wholeWon() }

        fun of(breakdown: List<MonthBreakdown>, days: Int, tagged: Map<String, Long> = emptyMap(), refunded: Map<String, Long> = emptyMap()) = StatsData(
            days = days,
            months = breakdown.mapIndexed { i, m ->
                val last = i == breakdown.lastIndex
                StatsMonth(
                    label = "${m.month.monthValue}월",
                    count = m.total.count,
                    unconverted = m.total.unconverted,
                    groups = m.categories.map {
                        val key = key(it.major, it.minor)
                        val amount = it.amount.wholeWon()
                        val taggedAmount = tagged[key] ?: 0L
                        val refundedAmount = refunded[key] ?: 0L
                        if (last) {
                            StatsGroup(key, it.major, it.minor, amount, it.count, if (refundedAmount > 0) taggedAmount else taggedAmount.coerceAtMost(amount), refundedAmount)
                        } else {
                            StatsGroup(key, it.major, it.minor, amount, it.count)
                        }
                    },
                )
            },
        )
    }
}
