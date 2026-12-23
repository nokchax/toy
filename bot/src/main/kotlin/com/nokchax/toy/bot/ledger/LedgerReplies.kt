package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.common.ledger.item.PaymentItems

fun paymentReply(payment: PaymentItems, note: String, buttons: List<List<Button>> = LedgerFormats.itemButtons(payment.transactionId)) = TextResponse("${LedgerFormats.paymentItems(payment)}\n$note", buttons)
