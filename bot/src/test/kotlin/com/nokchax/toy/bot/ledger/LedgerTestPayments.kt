package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import java.math.BigDecimal
import java.time.ZonedDateTime

/** 방금 김밥천국에서 9,000원을 쓴 결제를 저장하고 id 를 준다 */
fun LedgerTransactionRepository.saveKimbapPayment(chatId: Long, merchantRepository: LedgerMerchantRepository): Long {
    val merchant = merchantRepository.save(LedgerMerchant(chatId, "김밥천국", "김밥천국"))
    return save(LedgerTransaction(chatId, null, merchant.id, LedgerTransactionSource.MANUAL, ZonedDateTime.now(), BigDecimal("9000"), "KRW", null, 0)).id
}
