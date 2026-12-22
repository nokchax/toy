package com.nokchax.toy.common.ledger.tag

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerTag
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.ledger.summary.CategoryShare
import com.nokchax.toy.common.ledger.summary.Total
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZonedDateTime

data class TagView(
    val name: String,
    val startsOn: LocalDate?,
    val endsOn: LocalDate?,
    val payments: Int,
    val added: Int,
)

data class TagSummary(
    val name: String,
    val startsOn: LocalDate?,
    val endsOn: LocalDate?,
    val total: Total,
) {
    companion object {
        fun of(tag: LedgerTag, tagged: List<LedgerTransaction>) = TagSummary(tag.name, tag.startsOn, tag.endsOn, Total.of(tagged.filter { !it.canceled }))
    }
}

data class TagReport(
    val name: String,
    val startsOn: LocalDate?,
    val endsOn: LocalDate?,
    val total: Total,
    val categories: List<CategoryShare>,
    val days: List<DayTotal>,
    val payments: List<TaggedPayment>,
)

data class DayTotal(
    val date: LocalDate,
    val total: Total,
)

data class TaggedPayment(
    val transactionId: Long,
    val paidAt: ZonedDateTime,
    val merchant: String?,
    val amount: BigDecimal,
    val currency: String,
    val amountKrw: BigDecimal?,
    val category: Category?,
    val canceled: Boolean,
) {
    companion object {
        fun of(transaction: LedgerTransaction, merchant: String?) = TaggedPayment(
            transactionId = transaction.id,
            paidAt = transaction.paidAt,
            merchant = merchant,
            amount = transaction.amount,
            currency = transaction.currency,
            amountKrw = transaction.amountKrw,
            category = transaction.category,
            canceled = transaction.canceled,
        )
    }
}
