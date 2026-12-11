package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.ledger.item.ItemView
import com.nokchax.toy.common.ledger.item.NewItem
import com.nokchax.toy.common.ledger.item.PaymentInfo
import com.nokchax.toy.common.ledger.template.TemplateDraft
import java.math.BigDecimal

interface AnswerInterpreter {
    val enabled: Boolean

    fun interpret(payment: PaymentInfo, answer: String, categories: List<Category>): List<NewItem>

    fun interpretManual(text: String, categories: List<Category>): ManualExpense?

    fun interpretImage(payment: PaymentInfo, jpeg: ByteArray, caption: String?, categories: List<Category>): List<NewItem>

    fun revise(payment: PaymentInfo, current: List<ItemView>, request: String, categories: List<Category>): List<NewItem>

    fun interpretManualImage(jpeg: ByteArray, caption: String?, categories: List<Category>): ManualExpense?

    fun guessCategory(merchant: String, categories: List<Category>): String?

    fun draftTemplate(body: String, sender: String?, categories: List<Category>): TemplateDraft
}

data class ManualExpense(
    val merchant: String,
    val amount: BigDecimal,
    val items: List<NewItem>,
)

class InterpretException(
    message: String,
    val retryable: Boolean,
    cause: Throwable? = null,
    val configError: Boolean = false,
) : RuntimeException(message, cause) {
    val retryLater: Boolean get() = retryable || configError
}
