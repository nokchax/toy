package com.nokchax.toy.common.ledger.item

import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KLogger

/** 결제를 바꾼 일을 결제 id 와 함께 남긴다 */
internal fun KLogger.paymentChanged(transaction: LedgerTransaction, message: () -> String) = withLogFields(LogFields.TRANSACTION_ID to transaction.id) { info(message) }
