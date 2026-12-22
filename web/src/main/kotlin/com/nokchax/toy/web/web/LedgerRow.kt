package com.nokchax.toy.web.web

import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.function.initial
import com.nokchax.toy.common.function.toKoreanText
import com.nokchax.toy.common.ledger.item.ItemView
import com.nokchax.toy.common.ledger.query.TransactionView
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

data class DayGroup(val label: String, val date: String, val anchor: String?, val rows: List<LedgerRow>) {
    companion object {
        /** [linkedBefore] 날짜는 앞 목록에 이미 있으므로 달력에서 갈 자리(anchor)를 또 두지 않는다 */
        fun of(rows: List<LedgerRow>, linkedBefore: String? = null): List<DayGroup> = rows
            .groupBy { it.paidAt.toLocalDate() }
            .map { (date, sameDay) ->
                DayGroup(
                    label = date.toKoreanText(),
                    date = date.toString(),
                    anchor = "d-$date".takeIf { date.toString() != linkedBefore },
                    rows = sameDay,
                )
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
) {
    companion object {
        fun of(transaction: TransactionView): LedgerRow {
            val canceled = transaction.canceledAt != null
            val merchant = transaction.merchant ?: LedgerMerchant.UNKNOWN_NAME
            val bought = boughtText(transaction)
            val what = whatText(transaction, bought)
            val categoryKey = StatsData.key(transaction.major, transaction.category?.minor)
            return LedgerRow(
                paidAt = transaction.paidAt,
                time = transaction.paidAt.format(TIME),
                merchant = merchant,
                initial = merchant.initial(),
                what = what,
                title = bought ?: merchant,
                sub = if (bought != null) merchant else what,
                category = transaction.category?.let { it.minor ?: it.major },
                tags = transaction.tags,
                amount = amountText(transaction),
                krw = convertedText(transaction),
                paymentMethod = transaction.paymentMethod.orEmpty(),
                canceled = canceled,
                categoryKey = categoryKey,
                statsKey = categoryKey.takeIf { !canceled },
                krwValue = transaction.amountKrw?.takeIf { !canceled }?.wholeWon(),
            )
        }

        private fun boughtText(transaction: TransactionView): String? {
            if (transaction.items.isNotEmpty()) return itemsText(transaction.items)
            if (transaction.waitingForAnswer) return null
            return transaction.answer?.takeIf { it.isNotBlank() }
        }

        private fun whatText(transaction: TransactionView, bought: String?): String {
            if (bought == null && transaction.waitingForAnswer) return "답 기다리는 중"
            return bought?.takeIf { it.isNotBlank() } ?: transaction.paymentMethod.orEmpty()
        }

        private fun itemsText(items: List<ItemView>): String {
            val quantities = items.groupBy { it.name }.mapValues { (_, same) -> same.sumOf { it.quantity } }
            val shown = quantities.entries.take(SHOWN_ITEMS).joinToString(", ") { (name, quantity) -> if (quantity > 1) "$name ×$quantity" else name }
            val rest = quantities.size - SHOWN_ITEMS
            return if (rest > 0) "$shown 외 ${rest}개" else shown
        }

        private fun amountText(transaction: TransactionView): String {
            if (transaction.inWon) return transaction.amount.won()
            return "${transaction.amount.number()} ${transaction.currency}"
        }

        private fun convertedText(transaction: TransactionView): String? {
            if (transaction.inWon) return null
            return transaction.amountKrw?.let { "≈${it.won()}" }
        }

        private val TransactionView.waitingForAnswer get() = questionStatus in WAITING_STATUSES

        private val TransactionView.inWon get() = currency == "KRW"

        private val TIME = DateTimeFormatter.ofPattern("HH:mm")
        private val WAITING_STATUSES = setOf(LedgerQuestionStatus.WAITING, LedgerQuestionStatus.ASKED)
        private const val SHOWN_ITEMS = 2
    }
}
