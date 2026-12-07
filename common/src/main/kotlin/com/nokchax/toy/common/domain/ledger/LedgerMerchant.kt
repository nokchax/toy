package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import java.time.ZonedDateTime

@Entity
@Table(name = "ledger_merchants")
class LedgerMerchant(
    @Column(nullable = false)
    val chatId: Long,

    @Column(nullable = false, length = RAW_NAME_LENGTH)
    val rawName: String,

    // 묶어 볼 이름 (스타벅스강남점 → 스타벅스). 지금은 rawName 과 같다
    @Column(nullable = false, length = DISPLAY_NAME_LENGTH)
    var displayName: String,
) : BaseEntity() {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    var askPolicy: LedgerAskPolicy = LedgerAskPolicy.ASK
        protected set

    fun neverAsk() {
        askPolicy = LedgerAskPolicy.NEVER
    }

    // 은행 출금의 받는 쪽이 이 가맹점이면 결제로 넣는다 (전세대출 이자, 월세 등)
    @Column(nullable = false, length = 5)
    var recordWithdrawals: Boolean = false
        protected set

    fun recordWithdrawals(name: String, category: Category) {
        recordWithdrawals = true
        displayName = name
        remember(category)
        neverAsk()
    }

    fun stopRecordingWithdrawals() {
        recordWithdrawals = false
    }

    @Column(length = LedgerCategoryEntry.NAME_LENGTH)
    var categoryMajor: String? = null
        protected set

    @Column(length = LedgerCategoryEntry.NAME_LENGTH)
    var categoryMinor: String? = null
        protected set

    // 확신이 없어 분류를 못 정했어도 한 번만 추정한다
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
