package com.nokchax.toy.web.web

import com.nokchax.toy.common.ledger.query.TransactionView
import com.nokchax.toy.common.ledger.summary.CategoryAmount
import com.nokchax.toy.common.ledger.summary.MonthBreakdown

/** ledger-stats.js 가 읽는 통계 재료. 속성 이름이 그대로 JSON 이름이다 */
data class StatsData(val days: Int, val months: List<StatsMonth>) {
    data class StatsMonth(val label: String, val count: Int, val unconverted: Int, val groups: List<StatsGroup>)

    data class StatsGroup(val key: String, val major: String, val minor: String?, val amount: Long, val count: Int, val tagged: Long = 0)

    companion object {
        /** 태그 몫([tagged])은 고른 달인 마지막 달에만 붙는다 */
        fun of(breakdown: List<MonthBreakdown>, days: Int, tagged: Map<String, Long> = emptyMap()): StatsData {
            val previousMonths = breakdown.dropLast(1).map { month(it, it.categories.map(::group)) }
            val selectedMonth = breakdown.takeLast(1).map { month(it, it.categories.map { category -> taggedGroup(category, tagged) }) }
            return StatsData(days, previousMonths + selectedMonth)
        }

        fun tagged(transactions: List<TransactionView>): Map<String, Long> = transactions.counted()
            .filter { it.tags.isNotEmpty() }
            .groupBy { key(it.major, it.category?.minor) }
            .mapValues { (_, sameCategory) -> sameCategory.krwSum().wholeWon() }

        fun key(major: String, minor: String?): String = "$major>${minor.orEmpty()}"

        private fun month(breakdown: MonthBreakdown, groups: List<StatsGroup>) = StatsMonth(
            label = "${breakdown.month.monthValue}월",
            count = breakdown.total.count,
            unconverted = breakdown.total.unconverted,
            groups = groups,
        )

        private fun group(category: CategoryAmount) = StatsGroup(
            key = key(category.major, category.minor),
            major = category.major,
            minor = category.minor,
            amount = category.amount.wholeWon(),
            count = category.count,
        )

        private fun taggedGroup(category: CategoryAmount, tagged: Map<String, Long>): StatsGroup {
            val group = group(category)
            return group.copy(tagged = (tagged[group.key] ?: 0L).coerceAtMost(group.amount))
        }
    }
}
