package com.nokchax.toy.common.ledger

import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.function.number
import com.nokchax.toy.common.function.won
import java.math.BigDecimal

/** 원화는 9,000원, 외화는 5.5 USD */
fun BigDecimal.money(currency: String): String = if (currency == LedgerTransaction.KRW) won() else "${number()} $currency"

/** 볼펜 ×2. 하나면 이름만 */
fun itemLabel(name: String, quantity: Int): String = if (quantity > 1) "$name ×$quantity" else name
