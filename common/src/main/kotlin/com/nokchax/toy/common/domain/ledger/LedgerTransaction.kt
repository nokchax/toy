package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.ZonedDateTime

@Entity
@Table(name = "ledger_transactions")
class LedgerTransaction(
    @Column(nullable = false)
    val chatId: Long,

    val rawMessageId: Long?,

    merchantId: Long?,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    val source: LedgerTransactionSource,

    @Column(nullable = false)
    val paidAt: ZonedDateTime,

    // 원거래를 못 찾은 취소는 음수
    @Column(nullable = false, precision = 15, scale = 2)
    val amount: BigDecimal,

    @Column(nullable = false, length = 3)
    val currency: String,

    paymentMethod: String?,

    @Column(nullable = false)
    val installmentMonths: Int,
) : BaseEntity() {

    // 카드 알림의 가맹점이 결제 대행(네이버페이 등)이면 주문내역의 판매처로 바꾼다
    var merchantId: Long? = merchantId
        protected set

    fun changeMerchant(merchantId: Long) {
        this.merchantId = merchantId
    }

    @Column(length = PAYMENT_METHOD_LENGTH)
    var paymentMethod: String? = paymentMethod
        protected set

    fun changePaymentMethod(paymentMethod: String?) {
        this.paymentMethod = paymentMethod
    }

    var canceledAt: ZonedDateTime? = null
        protected set

    // 금액이 가장 큰 품목의 분류
    @Column(length = LedgerCategoryEntry.NAME_LENGTH)
    var categoryMajor: String? = null
        protected set

    @Column(length = LedgerCategoryEntry.NAME_LENGTH)
    var categoryMinor: String? = null
        protected set

    val category: Category? get() = categoryMajor?.let { Category(it, categoryMinor) }

    // 외화는 결제일 환율로 환산할 때까지 null
    @Column(precision = 15, scale = 2)
    var amountKrw: BigDecimal? = if (currency == KRW) amount else null
        protected set

    // 수수료 포함
    @Column(precision = 18, scale = 6)
    var fxRate: BigDecimal? = null
        protected set

    @Column(nullable = false)
    var orderLookupAttempts: Int = 0
        protected set

    // null 이면 찾지 않는다 (찾았거나 다 해 봤거나 대상이 아님)
    var orderLookupAt: ZonedDateTime? = null
        protected set

    fun scheduleOrderLookup(at: ZonedDateTime) {
        orderLookupAt = at
    }

    fun orderLookupMissed(next: ZonedDateTime?) {
        orderLookupAttempts++
        orderLookupAt = next
    }

    fun orderFound() {
        orderLookupAttempts++
        orderLookupAt = null
    }

    fun convert(rate: BigDecimal) {
        fxRate = rate
        amountKrw = amount.multiply(rate).setScale(0, RoundingMode.HALF_UP).setScale(2)
    }

    fun cancel(at: ZonedDateTime) {
        canceledAt = at
    }

    fun restore() {
        canceledAt = null
    }

    fun categorize(category: Category?) {
        categoryMajor = category?.major
        categoryMinor = category?.minor
    }

    companion object {
        const val PAYMENT_METHOD_LENGTH = 32
        const val KRW = "KRW"
    }
}

enum class LedgerTransactionSource {
    NOTIFICATION,
    MANUAL,
}
