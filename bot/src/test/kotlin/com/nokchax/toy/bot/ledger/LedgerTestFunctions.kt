package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.item.NewItem
import com.nokchax.toy.common.ledger.item.PaymentInfo
import org.mockito.ArgumentMatchers.any
import java.math.BigDecimal
import java.time.ZonedDateTime

/** 신한카드 승인 문자를 받은 것처럼 결제를 만든다. [paidAt] 은 문자에 찍히는 `MM/dd HH:mm` */
fun LedgerIngestService.payByCard(chatId: Long, amount: String, paidAt: String, merchant: String) = ingestNotification(chatId, "card", "신한카드(1234)승인 홍*동 ${amount}원 $paidAt $merchant")

/** 하나카드 문자로 쿠팡이츠 21,000원 결제를 만든다. 산 것은 [chicken] 과 [coke] 다 */
fun LedgerIngestService.payCoupangEats(chatId: Long) = ingestNotification(chatId, "card", "하나0*3*체크승인 김*현 21,000원11/29 17:13 쿠팡이츠")

val chicken = NewItem("치킨", 1, BigDecimal("18000"), Category("식비", "배달"), null)
val coke = NewItem("콜라", 2, BigDecimal("3000"), Category("식비", "간식/카페"), "동료 것")

/** Kotlin 의 non-null 인자라 any() 가 돌려주는 null 대신 빈 결제를 넘긴다 */
fun anyPaymentInfo(): PaymentInfo = any(PaymentInfo::class.java) ?: PaymentInfo("", BigDecimal.ZERO, "KRW", ZonedDateTime.now(), null)
