package com.nokchax.toy.common.ledger.item

import com.nokchax.toy.common.domain.ledger.Category
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class MergeSameItemsTest {
    private val food = Category("식비", "간식")

    @Test
    fun `이름 · 단가 · 분류 · 메모가 같은 품목은 수량과 금액을 합친다`() {
        val merged = LedgerItemService.mergeSame(listOf(item("커피", 1, "4500"), item("빵", 1, "3000"), item("커피", 2, "9000.00")))

        assertThat(merged).containsExactly(item("커피", 3, "13500.00"), item("빵", 1, "3000"))
    }

    @Test
    fun `단가 · 분류 · 메모가 다르면 따로 둔다`() {
        val items = listOf(
            item("커피", 1, "4500"),
            item("커피", 1, "5000"),
            item("커피", 1, null),
            item("커피", 1, "4500").copy(category = Category("식비")),
            item("커피", 1, "4500").copy(memo = "선물"),
        )

        assertThat(LedgerItemService.mergeSame(items)).isEqualTo(items)
    }

    @Test
    fun `금액을 모르는 품목끼리 합치면 금액은 계속 모른다`() {
        assertThat(LedgerItemService.mergeSame(listOf(item("물", 1, null), item("물", 2, null)))).containsExactly(item("물", 3, null))
    }

    private fun item(name: String, quantity: Int, amount: String?) = NewItem(name, quantity, amount?.let { BigDecimal(it) }, food, null)
}
