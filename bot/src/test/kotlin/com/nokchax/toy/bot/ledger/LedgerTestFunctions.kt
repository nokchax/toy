package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.item.PaymentInfo
import org.mockito.ArgumentMatchers.any
import java.math.BigDecimal
import java.time.ZonedDateTime

/** 신한카드 승인 문자를 받은 것처럼 결제를 만든다. [paidAt] 은 문자에 찍히는 `MM/dd HH:mm` */
fun LedgerIngestService.payByCard(chatId: Long, amount: String, paidAt: String, merchant: String) = ingestNotification(chatId, "card", "신한카드(1234)승인 홍*동 ${amount}원 $paidAt $merchant")

/** Kotlin 의 non-null 인자라 any() 가 돌려주는 null 대신 빈 결제를 넘긴다 */
fun anyPaymentInfo(): PaymentInfo = any(PaymentInfo::class.java) ?: PaymentInfo("", BigDecimal.ZERO, "KRW", ZonedDateTime.now(), null)
