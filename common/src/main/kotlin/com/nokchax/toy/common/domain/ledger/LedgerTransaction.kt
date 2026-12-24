package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import com.nokchax.toy.common.exception.botError
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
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

    @Column(nullable = false, precision = 15, scale = 2)
    val amount: BigDecimal,

    @Column(nullable = false, length = 3)
    val currency: String,

    paymentMethod: String?,

    @Column(nullable = false)
    val installmentMonths: Int,
) : BaseEntity() {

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

    val canceled: Boolean get() = canceledAt != null

    val spending: Boolean get() = amount.signum() > 0

    @Column(length = LedgerCategoryEntry.NAME_LENGTH)
    var categoryMajor: String? = null
        protected set

    @Column(length = LedgerCategoryEntry.NAME_LENGTH)
    var categoryMinor: String? = null
        protected set

    val category: Category? get() = categoryMajor?.let { Category(it, categoryMinor) }

    @Column(precision = 15, scale = 2)
    var amountKrw: BigDecimal? = if (currency == KRW) amount else null
        protected set

    val unconverted: Boolean get() = amountKrw == null && currency != KRW

    @Column(precision = 18, scale = 6)
    var fxRate: BigDecimal? = null
        protected set

    @Column(nullable = false)
    var orderLookupAttempts: Int = 0
        protected set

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

interface LedgerTransactionRepository : JpaRepository<LedgerTransaction, Long> {
    fun findTop500ByChatIdAndPaidAtGreaterThanEqualOrderByPaidAtDesc(chatId: Long, since: ZonedDateTime): List<LedgerTransaction>

    fun findAllByChatIdAndPaidAtGreaterThanEqualAndPaidAtLessThanOrderByPaidAtDesc(chatId: Long, from: ZonedDateTime, to: ZonedDateTime): List<LedgerTransaction>

    fun findByRawMessageId(rawMessageId: Long): LedgerTransaction?

    /** paymentMethod 가 null 이면 결제수단이 없는 결제와 맞춘다 */
    fun findAllByChatIdAndSourceAndPaidAtAndAmountAndCurrencyAndPaymentMethodOrderById(
        chatId: Long,
        source: LedgerTransactionSource,
        paidAt: ZonedDateTime,
        amount: BigDecimal,
        currency: String,
        paymentMethod: String?,
    ): List<LedgerTransaction>

    fun findAllByChatIdAndPaidAtGreaterThanEqualAndPaidAtLessThan(chatId: Long, from: ZonedDateTime, to: ZonedDateTime): List<LedgerTransaction>

    fun findTop20ByMerchantIdAndAmountAndCurrencyAndCanceledAtIsNullAndIdNotOrderByPaidAtDesc(
        merchantId: Long,
        amount: BigDecimal,
        currency: String,
        id: Long,
    ): List<LedgerTransaction>

    fun findAllByMerchantIdAndCategoryMajorIsNullAndCanceledAtIsNull(merchantId: Long): List<LedgerTransaction>

    @Query("SELECT DISTINCT t.chatId FROM LedgerTransaction t WHERE t.paidAt >= :from AND t.paidAt < :to")
    fun findChatIdsPaidBetween(from: ZonedDateTime, to: ZonedDateTime): List<Long>

    fun findTop20ByChatIdAndOrderLookupAtLessThanEqualAndCanceledAtIsNullOrderByOrderLookupAt(chatId: Long, now: ZonedDateTime): List<LedgerTransaction>

    fun findTop50ByAmountKrwIsNullOrderById(): List<LedgerTransaction>

    @Query(
        """
        SELECT t FROM LedgerTransaction t
         WHERE t.chatId = :chatId AND t.amount = :amount AND t.currency = :currency
           AND t.canceledAt IS NULL AND t.paidAt BETWEEN :from AND :to
         ORDER BY t.paidAt DESC
        """,
    )
    fun findCancelTargets(chatId: Long, amount: BigDecimal, currency: String, from: ZonedDateTime, to: ZonedDateTime): List<LedgerTransaction>

    @Modifying
    @Query(
        """
        UPDATE LedgerTransaction t SET t.categoryMajor = :toMajor, t.categoryMinor = :toMinor
         WHERE t.chatId = :chatId AND t.categoryMajor = :major AND (:minor IS NULL OR t.categoryMinor = :minor)
        """,
    )
    fun moveCategory(chatId: Long, major: String, minor: String?, toMajor: String, toMinor: String?): Int
}

fun LedgerTransactionRepository.getInChat(chatId: Long, transactionId: Long): LedgerTransaction = findById(transactionId).orElse(null)?.takeIf { it.chatId == chatId } ?: botError("없는 결제다옹: #$transactionId")
