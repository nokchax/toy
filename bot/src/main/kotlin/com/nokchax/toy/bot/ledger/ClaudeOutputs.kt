package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.ledger.item.NewItem
import com.nokchax.toy.common.ledger.template.TemplateDraft
import java.math.BigDecimal

data class ItemsOutput(
    val items: List<ItemOutput>,
) {
    fun toNewItems(): List<NewItem> = items.map { it.toNewItem() }
}

data class GuessOutput(
    val category: String,
    val confident: Boolean,
) {
    fun confidentCategory(): String? = category.takeIf { confident && it.isNotBlank() }
}

data class TemplateDraftOutput(
    val name: String,
    val pattern: String,
    val payment: Boolean,
    val kind: String,
    val currency: String,
    val paymentMethod: String,
    val withdrawal: Boolean,
) {
    fun toDraft() = TemplateDraft(
        name = name,
        pattern = pattern,
        fieldMappings = if (payment) paymentMappings() else emptyMap(),
        isPayment = payment,
    )

    private fun paymentMappings(): Map<String, String> = buildMap {
        if (kind.equals("CANCEL", ignoreCase = true)) put("kind", "CANCEL")
        if (currency.isNotBlank()) put("currency", currency.trim())
        if (paymentMethod.isNotBlank()) put("paymentMethod", paymentMethod.trim())
        if (withdrawal) put("withdrawal", "true")
    }
}

data class ManualOutput(
    val expense: Boolean,
    val merchant: String,
    val amount: Long,
    val items: List<ItemOutput>,
) {
    /** 지출이 아니면 null */
    fun toExpense(): ManualExpense? {
        if (!expense || amount <= 0) return null
        return ManualExpense(merchant, BigDecimal.valueOf(amount), items.map { it.toNewItem() })
    }
}

data class ItemOutput(
    val name: String,
    val quantity: Int,
    val amount: Long,
    val category: String,
    val memo: String,
) {
    fun toNewItem() = NewItem(
        name = name,
        quantity = quantity,
        amount = BigDecimal.valueOf(amount).takeIf { amount > 0 },
        category = Category.parse(category),
        memo = memo.ifBlank { null },
    )
}
