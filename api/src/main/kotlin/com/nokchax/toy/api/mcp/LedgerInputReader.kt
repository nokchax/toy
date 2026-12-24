package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import com.nokchax.toy.common.ledger.item.NewItem
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component
import java.math.BigDecimal

/** 결제 도구가 받은 분류 이름과 품목을 읽는다. 분류는 있는 것만 받는다 */
@Component
class LedgerInputReader(
    private val categoryService: LedgerCategoryService,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    fun category(name: String): Category = chosenCategory(name, categoryService.choices(chatId))

    fun items(items: List<ItemInput>): List<NewItem> {
        if (items.isEmpty()) botError("품목이 하나는 있어야 한다옹")
        val choices = categoryService.choices(chatId)
        return items.map { it.toNewItem(chosenCategory(it.category, choices)) }
    }

    private fun chosenCategory(name: String, choices: List<Category>): Category {
        val category = Category.parse(name)
        if (category !in choices) botError("없는 분류다옹: $name (ledger_categories 에서 골라줘라옹)")
        return category
    }
}

data class ItemInput(
    @field:McpToolParam(description = "품목 이름") val name: String,
    @field:McpToolParam(description = "수량. 없으면 1", required = false) val quantity: Int?,
    @field:McpToolParam(description = "이 품목에 쓴 금액 (수량만큼 합친 금액). 모르면 비운다", required = false) val amount: BigDecimal?,
    @field:McpToolParam(description = "ledger_categories 의 이름 하나 (예: \"생활용품 > 필기구\")") val category: String,
    @field:McpToolParam(description = "메모", required = false) val memo: String?,
) {
    fun toNewItem(category: Category) = NewItem(name, quantity ?: 1, amount, category, memo)
}
