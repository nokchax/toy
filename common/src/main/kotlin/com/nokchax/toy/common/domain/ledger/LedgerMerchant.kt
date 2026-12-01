package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import java.time.ZonedDateTime

/** 가맹점. 알림에 처음 찍힐 때 자동으로 생긴다 */
@Entity
@Table(name = "ledger_merchants")
class LedgerMerchant(
    @Column(nullable = false)
    val chatId: Long,

    /** 알림에 찍힌 이름 그대로 */
    @Column(nullable = false, length = RAW_NAME_LENGTH)
    val rawName: String,

    /** 묶어 볼 이름 (스타벅스강남점 → 스타벅스). 지금은 rawName 과 같다 */
    @Column(nullable = false, length = DISPLAY_NAME_LENGTH)
    var displayName: String,
) : BaseEntity() {

    /** 이 가맹점의 결제를 물을지 */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    var askPolicy: LedgerAskPolicy = LedgerAskPolicy.ASK
        protected set

    fun neverAsk() {
        askPolicy = LedgerAskPolicy.NEVER
    }

    /** 이 가게의 분류 (마지막으로 정한 것). 다음 결제를 처음부터 이 분류로 넣는다 */
    @Column(length = LedgerCategoryEntry.NAME_LENGTH)
    var categoryMajor: String? = null
        protected set

    @Column(length = LedgerCategoryEntry.NAME_LENGTH)
    var categoryMinor: String? = null
        protected set

    /** 가게 이름으로 분류를 추정한 시각. 한 번만 추정한다 (확신이 없어 못 정했어도) */
    var categoryGuessedAt: ZonedDateTime? = null
        protected set

    val category: Category? get() = categoryMajor?.let { Category(it, categoryMinor) }

    fun remember(category: Category) {
        categoryMajor = category.major
        categoryMinor = category.minor
    }

    fun guessed(at: ZonedDateTime) {
        categoryGuessedAt = at
    }

    companion object {
        const val RAW_NAME_LENGTH = 128
        const val DISPLAY_NAME_LENGTH = 64
    }
}
