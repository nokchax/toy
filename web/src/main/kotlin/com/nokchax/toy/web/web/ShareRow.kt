package com.nokchax.toy.web.web

import com.nokchax.toy.common.function.won
import com.nokchax.toy.common.ledger.query.TransactionView
import com.nokchax.toy.common.ledger.summary.CategoryShare
import com.nokchax.toy.common.ledger.summary.MinorShare
import java.math.BigDecimal
import kotlin.math.roundToInt

data class ShareRow(
    val major: String,
    val minors: String,
    val amount: String,
    val percent: Int,
    val widthStyle: String,
    val colorClass: String,
) {
    companion object {
        fun untagged(transactions: List<TransactionView>, monthTotal: BigDecimal): List<ShareRow> {
            val shares = transactions.counted()
                .filter { it.tags.isEmpty() }
                .groupBy { it.major }
                .map { (major, sameMajor) -> categoryShare(major, sameMajor, monthTotal) }
                .filter { it.amount.signum() > 0 }
                .sortedByDescending { it.amount }
            return top(shares)
        }

        fun top(shares: List<CategoryShare>): List<ShareRow> {
            val shown = shares.take(SHOWN).mapIndexed { index, share -> of(share, index) }
            val rest = shares.drop(SHOWN)
            if (rest.isEmpty()) return shown
            return shown + others(rest)
        }

        private fun categoryShare(major: String, transactions: List<TransactionView>, monthTotal: BigDecimal): CategoryShare {
            val amount = transactions.krwSum()
            return CategoryShare(major, amount, amount.shareOf(monthTotal), minorShares(transactions))
        }

        private fun minorShares(transactions: List<TransactionView>): List<MinorShare> = transactions
            .filter { it.category?.minor != null }
            .groupBy { it.category!!.minor!! }
            .map { (minor, sameMinor) -> MinorShare(minor, sameMinor.krwSum()) }
            .sortedByDescending { it.amount }

        private fun of(share: CategoryShare, index: Int) = row(share.major, share.minors.map { it.minor }, share.amount, share.ratio, index)

        private fun others(rest: List<CategoryShare>) = row("그 외", rest.map { it.major }, rest.sumOf { it.amount }, rest.sumOf { it.ratio }, SHOWN)

        private fun row(name: String, details: List<String>, amount: BigDecimal, ratio: Double, index: Int) = ShareRow(
            major = name,
            minors = details.joinToString(" · "),
            amount = amount.won(),
            percent = (ratio * 100).roundToInt(),
            widthStyle = widthStyle(ratio),
            colorClass = "c${index + 1}",
        )

        private const val SHOWN = 4
    }
}
