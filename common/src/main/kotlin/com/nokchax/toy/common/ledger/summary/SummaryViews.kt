package com.nokchax.toy.common.ledger.summary

import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import java.math.BigDecimal
import java.time.YearMonth

data class Total(
    val amount: BigDecimal,
    val count: Int,
    val unconverted: Int,
) {
    companion object {
        fun of(list: List<LedgerTransaction>) = Total(
            amount = list.mapNotNull { it.amountKrw }.fold(BigDecimal.ZERO, BigDecimal::add),
            count = list.size,
            unconverted = list.count { it.amountKrw == null },
        )
    }
}

data class CategoryShare(
    val major: String,
    val amount: BigDecimal,
    val ratio: Double,
    val minors: List<MinorShare>,
) {
    companion object {
        /** 큰 금액부터. 원화로 못 바꾼 결제는 뺀다 */
        fun listOf(transactions: List<LedgerTransaction>): List<CategoryShare> {
            val total = Total.of(transactions).amount
            return transactions.filter { it.amountKrw != null }
                .groupBy { it.categoryMajor ?: LedgerSummaryService.UNCATEGORIZED }
                .map { (major, rows) -> of(major, rows, total) }
                .sortedByDescending { it.amount }
        }

        private fun of(major: String, rows: List<LedgerTransaction>, total: BigDecimal): CategoryShare {
            val amount = Total.of(rows).amount
            return CategoryShare(major, amount, ratio(amount, total), MinorShare.listOf(rows))
        }

        private fun ratio(part: BigDecimal, total: BigDecimal): Double = if (total.signum() == 0) 0.0 else part.toDouble() / total.toDouble()
    }
}

data class MinorShare(
    val minor: String,
    val amount: BigDecimal,
) {
    companion object {
        /** 큰 금액부터. 소분류가 없는 결제는 뺀다 */
        fun listOf(transactions: List<LedgerTransaction>): List<MinorShare> = transactions.filter { it.categoryMinor != null }
            .groupBy { it.categoryMinor!! }
            .map { (minor, rows) -> MinorShare(minor, Total.of(rows).amount) }
            .sortedByDescending { it.amount }
    }
}

data class MerchantTotal(
    val merchant: String,
    val amount: BigDecimal,
    val count: Int,
)

data class MonthBreakdown(
    val month: YearMonth,
    val total: Total,
    val categories: List<CategoryAmount>,
) {
    companion object {
        fun of(month: YearMonth, transactions: List<LedgerTransaction>) = MonthBreakdown(month, Total.of(transactions), CategoryAmount.listOf(transactions))
    }
}

data class CategoryAmount(
    val major: String,
    val minor: String?,
    val amount: BigDecimal,
    val count: Int,
) {
    companion object {
        fun listOf(transactions: List<LedgerTransaction>): List<CategoryAmount> = transactions
            .groupBy { (it.categoryMajor ?: LedgerSummaryService.UNCATEGORIZED) to it.categoryMinor }
            .map { (category, rows) -> CategoryAmount(category.first, category.second, Total.of(rows).amount, rows.size) }
    }
}

data class Overview(
    val today: Total,
    val week: Total,
    val month: Total,
    val previousMonthSoFar: Total,
    val categories: List<CategoryShare>,
)

data class MonthReport(
    val month: YearMonth,
    val total: Total,
    val previous: Total,
    val dailyAverage: BigDecimal,
    val categories: List<CategoryShare>,
    val topMerchants: List<MerchantTotal>,
)
