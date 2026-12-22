package com.nokchax.toy.common.ledger.item

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerItem
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerItemSource
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.findOf
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.function.trimToNull
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.math.RoundingMode

/** 결제의 품목과 분류를 저장한다. 결제의 분류는 가맹점에도 기억해 둔다 */
@Component
class LedgerItemWriter(
    private val itemRepository: LedgerItemRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val categoryService: LedgerCategoryService,
) {
    /** 품목을 모두 바꾸고, 결제는 가장 비싼 품목의 분류로 맞춘다 */
    fun replace(transaction: LedgerTransaction, items: List<NewItem>, source: LedgerItemSource): List<ItemView> {
        itemRepository.deleteAllByTransactionId(transaction.id)
        val merged = mergeSame(items.map { normalize(transaction.chatId, it) })
        val saved = itemRepository.saveAll(merged.map { it.toItem(transaction.id, source) })
        categorize(transaction, saved.maxByOrNull { it.amount ?: BigDecimal.ZERO }?.category)
        return saved.map { ItemView.of(it) }
    }

    /** 결제와 품목의 분류를 모두 [category] 로 바꾼다 */
    fun recategorize(transaction: LedgerTransaction, category: Category) {
        itemRepository.findAllByTransactionIdInOrderById(listOf(transaction.id)).forEach { it.categorize(category) }
        categorize(transaction, category)
    }

    private fun categorize(transaction: LedgerTransaction, category: Category?) {
        transaction.categorize(category)
        category?.let { merchantRepository.findOf(transaction)?.remember(it) }
    }

    private fun normalize(chatId: Long, item: NewItem) = NewItem(
        name = item.name.trim().ifEmpty { UNNAMED }.ellipsis(LedgerItem.NAME_LENGTH),
        quantity = item.quantity.coerceAtLeast(1),
        amount = item.amount?.takeIf { it.signum() > 0 },
        category = categoryService.resolve(chatId, item.category.label),
        memo = item.memo.trimToNull()?.ellipsis(LedgerItem.MEMO_LENGTH),
    )

    private fun NewItem.toItem(transactionId: Long, source: LedgerItemSource) = LedgerItem(transactionId, name, quantity, amount, category.major, category.minor, memo, source)

    companion object {
        private const val UNNAMED = "(이름 없음)"

        /** 이름 · 단가 · 분류 · 메모가 같은 품목을 한 줄로 합친다 */
        internal fun mergeSame(items: List<NewItem>): List<NewItem> = items.groupBy { MergeKey.of(it) }.values.map { same -> same.reduce(::merge) }

        private fun merge(merged: NewItem, next: NewItem): NewItem = merged.copy(
            quantity = merged.quantity + next.quantity,
            amount = if (merged.amount == null || next.amount == null) null else merged.amount + next.amount,
        )
    }

    private data class MergeKey(val name: String, val unitPrice: BigDecimal?, val category: Category, val memo: String?) {
        companion object {
            fun of(item: NewItem) = MergeKey(item.name, unitPrice(item), item.category, item.memo)

            private fun unitPrice(item: NewItem): BigDecimal? = item.amount?.divide(item.quantity.toBigDecimal(), 2, RoundingMode.HALF_UP)?.stripTrailingZeros()
        }
    }
}
