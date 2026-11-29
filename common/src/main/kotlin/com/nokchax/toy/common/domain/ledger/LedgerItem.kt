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

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    val category: LedgerCategory,

    @Column(length = MEMO_LENGTH)
    val memo: String?,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    val source: LedgerItemSource,
) : BaseEntity() {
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
}

/** 분류. LLM 에는 이 목록 안에서만 고르게 한다. 바꾸고 싶어지면 테이블로 뺀다 (docs/ledger-plan.md) */
enum class LedgerCategory(val label: String) {
    FOOD("식비"),
    CAFE("카페/간식"),
    GROCERY("장보기"),
    TRANSPORT("교통"),
    SHOPPING("쇼핑"),
    SUBSCRIPTION("구독"),
    HOUSING("주거/통신"),
    MEDICAL("의료"),
    LEISURE("문화/여가"),
    ETC("기타"),
}
