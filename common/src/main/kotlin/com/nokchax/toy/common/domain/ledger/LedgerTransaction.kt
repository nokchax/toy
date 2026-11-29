package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import java.math.BigDecimal
import java.time.ZonedDateTime

/** 결제 한 건. 모든 지출의 뼈대 */
@Entity
@Table(name = "ledger_transactions")
class LedgerTransaction(
    @Column(nullable = false)
    val chatId: Long,

    /** 원문 id. 원문 하나에 결제 하나 (unique) */
    val rawMessageId: Long?,

    val merchantId: Long?,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    val source: LedgerTransactionSource,

    @Column(nullable = false)
    val paidAt: ZonedDateTime,

    /** 원거래를 못 찾은 취소는 음수 */
    @Column(nullable = false, precision = 15, scale = 2)
    val amount: BigDecimal,

    @Column(nullable = false, length = 3)
    val currency: String,

    @Column(length = PAYMENT_METHOD_LENGTH)
    val paymentMethod: String?,

    @Column(nullable = false)
    val installmentMonths: Int,
) : BaseEntity() {

    var canceledAt: ZonedDateTime? = null
        protected set

    /** 대표 대분류 (금액이 가장 큰 품목의 분류). 품목이 없으면 null */
    @Column(length = LedgerCategoryEntry.NAME_LENGTH)
    var categoryMajor: String? = null
        protected set

    @Column(length = LedgerCategoryEntry.NAME_LENGTH)
    var categoryMinor: String? = null
        protected set

    val category: Category? get() = categoryMajor?.let { Category(it, categoryMinor) }

    fun cancel(at: ZonedDateTime) {
        canceledAt = at
    }

    fun categorize(category: Category?) {
        categoryMajor = category?.major
        categoryMinor = category?.minor
    }

    companion object {
        const val PAYMENT_METHOD_LENGTH = 32
    }
}

enum class LedgerTransactionSource {
    NOTIFICATION,
    MANUAL,
}
