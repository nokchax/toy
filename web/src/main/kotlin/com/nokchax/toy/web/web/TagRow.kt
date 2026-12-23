package com.nokchax.toy.web.web

import com.nokchax.toy.common.function.won
import com.nokchax.toy.common.ledger.query.TransactionView
import java.math.BigDecimal
import kotlin.math.roundToInt

data class TagRow(
    val name: String,
    val count: Int,
    val amount: String,
    val percent: Int,
    val widthStyle: String,
    val anchor: String,
) {
    private data class TagTotal(val name: String, val count: Int, val amount: BigDecimal)

    companion object {
        fun of(transactions: List<TransactionView>, monthTotal: BigDecimal): List<TagRow> = tagTotals(transactions)
            .sortedWith(compareByDescending<TagTotal> { it.amount }.thenBy { it.name })
            .map { row(it, monthTotal) }

        fun stackStyle(transactions: List<TransactionView>, monthTotal: BigDecimal): String? {
            val tagged = transactions.counted().filter { it.tags.isNotEmpty() }
            if (tagged.isEmpty() || monthTotal.signum() <= 0) return null
            return widthStyle(tagged.krwSum().shareOf(monthTotal))
        }

        private fun tagTotals(transactions: List<TransactionView>): List<TagTotal> = transactions.counted()
            .flatMap { transaction -> transaction.tags.distinct().map { tag -> tag to transaction } }
            .groupBy({ (tag, _) -> tag }, { (_, transaction) -> transaction })
            .map { (tag, tagged) -> TagTotal(tag, tagged.size, tagged.krwSum()) }

        private fun row(total: TagTotal, monthTotal: BigDecimal): TagRow {
            val ratio = total.amount.shareOf(monthTotal)
            return TagRow(
                name = total.name,
                count = total.count,
                amount = total.amount.won(),
                percent = (ratio.coerceIn(0.0, 1.0) * 100).roundToInt(),
                widthStyle = widthStyle(ratio),
                anchor = "t-${total.name}",
            )
        }
    }
}
