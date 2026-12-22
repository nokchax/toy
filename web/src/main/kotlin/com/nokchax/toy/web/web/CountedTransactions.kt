package com.nokchax.toy.web.web

import com.nokchax.toy.common.ledger.query.TransactionView
import com.nokchax.toy.common.ledger.summary.LedgerSummaryService
import java.math.BigDecimal

/** 합계에 드는 결제: 취소하지 않았고 원화 금액이 있는 것 */
fun List<TransactionView>.counted(): List<TransactionView> = filter { it.canceledAt == null && it.amountKrw != null }

/** [counted] 로 거른 목록에만 쓴다 */
fun List<TransactionView>.krwSum(): BigDecimal = fold(BigDecimal.ZERO) { sum, transaction -> sum + transaction.amountKrw!! }

val TransactionView.major: String get() = category?.major ?: LedgerSummaryService.UNCATEGORIZED

fun BigDecimal.shareOf(total: BigDecimal): Double = if (total.signum() > 0) toDouble() / total.toDouble() else 0.0
