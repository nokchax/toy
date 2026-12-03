package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import java.math.BigDecimal

/** 결제에서 산 품목. 답 · 수동 입력을 LLM 으로 해석해서 만든다 */
@Entity
@Table(name = "ledger_items")
class LedgerItem(
    @Column(nullable = false)
    val transactionId: Long,

    @Column(nullable = false, length = NAME_LENGTH)
    val name: String,

    @Column(nullable = false)
    val quantity: Int,

    /** 이 품목에 쓴 금액. 모르면 null */
    @Column(precision = 15, scale = 2)
    val amount: BigDecimal?,

    categoryMajor: String,
    categoryMinor: String?,

    @Column(length = MEMO_LENGTH)
    val memo: String?,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    val source: LedgerItemSource,
) : BaseEntity() {
    /** 대분류 (ledger_categories 의 이름) */
    @Column(nullable = false, length = LedgerCategoryEntry.NAME_LENGTH)
    var categoryMajor: String = categoryMajor
        protected set

    /** 소분류. 없으면 null */
    @Column(length = LedgerCategoryEntry.NAME_LENGTH)
    var categoryMinor: String? = categoryMinor
        protected set

    val category: Category get() = Category(categoryMajor, categoryMinor)

    /** 분류 바꾸기 버튼으로 사람이 고친다 */
    fun categorize(category: Category) {
        categoryMajor = category.major
        categoryMinor = category.minor
    }

    companion object {
        const val NAME_LENGTH = 255
        const val MEMO_LENGTH = 255
    }
}

enum class LedgerItemSource {
    /** 질문에 한 답 */
    ANSWER,

    /** 질문 없이 보낸 수동 입력 */
    MANUAL,

    /** 묻지 않고 같은 가게 · 같은 금액의 지난 결제 품목을 그대로 씀 */
    HISTORY,
}
