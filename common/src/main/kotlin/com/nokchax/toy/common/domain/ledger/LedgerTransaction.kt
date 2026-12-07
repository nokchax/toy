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

/** 결제 한 건. 모든 지출의 뼈대 */
@Entity
@Table(name = "ledger_transactions")
class LedgerTransaction(
    @Column(nullable = false)
    val chatId: Long,

    /** 원문 id. 원문 하나에 결제 하나 (unique) */
    val rawMessageId: Long?,

    merchantId: Long?,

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

    paymentMethod: String?,

    @Column(nullable = false)
    val installmentMonths: Int,
) : BaseEntity() {

    /** 가맹점. 카드 알림의 가맹점이 "네이버페이" 같은 결제 대행이면 주문내역의 판매처로 바꾼다 */
    var merchantId: Long? = merchantId
        protected set

    fun changeMerchant(merchantId: Long) {
        this.merchantId = merchantId
    }

    /** 결제수단 ("신한카드(1234)"). 알림에서 온 값이지만 사람이 고칠 수 있다. null 이면 모름 */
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

    /** 대표 대분류 (금액이 가장 큰 품목의 분류). 품목이 없으면 null */
    @Column(length = LedgerCategoryEntry.NAME_LENGTH)
    var categoryMajor: String? = null
        protected set

    @Column(length = LedgerCategoryEntry.NAME_LENGTH)
    var categoryMinor: String? = null
        protected set

    val category: Category? get() = categoryMajor?.let { Category(it, categoryMinor) }

    /** 원화 금액. 원화 결제면 amount 그대로, 외화면 bot 이 결제일 환율로 채운다 (그 전까지 null) */
    @Column(precision = 15, scale = 2)
    var amountKrw: BigDecimal? = if (currency == KRW) amount else null
        protected set

    val unconverted: Boolean get() = amountKrw == null && currency != KRW

    /** 환산에 쓴 환율 (수수료 포함). 원화 결제면 null */
    @Column(precision = 18, scale = 6)
    var fxRate: BigDecimal? = null
        protected set

    /** 주문내역을 찾아본 횟수 (7단계) */
    @Column(nullable = false)
    var orderLookupAttempts: Int = 0
        protected set

    /** 다음에 주문내역을 찾을 시각. null 이면 찾지 않는다 (찾았거나 다 해 봤거나 대상이 아님) */
    var orderLookupAt: ZonedDateTime? = null
        protected set

    /** 주문내역 찾기를 예약한다 (알림으로 들어온 원화 결제만) */
    fun scheduleOrderLookup(at: ZonedDateTime) {
        orderLookupAt = at
    }

    /** 이번에 못 찾음. next 가 null 이면 그만 찾는다 */
    fun orderLookupMissed(next: ZonedDateTime?) {
        orderLookupAttempts++
        orderLookupAt = next
    }

    fun orderFound() {
        orderLookupAttempts++
        orderLookupAt = null
    }

    /** 외화 결제를 원화로 환산한다. rate 는 수수료까지 반영한 외화 1 단위 = 원 */
    fun convert(rate: BigDecimal) {
        fxRate = rate
        amountKrw = amount.multiply(rate).setScale(0, RoundingMode.HALF_UP).setScale(2)
    }

    fun cancel(at: ZonedDateTime) {
        canceledAt = at
    }

    /** 잘못 취소한 결제를 되살린다 */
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

    fun findByRawMessageId(rawMessageId: Long): LedgerTransaction?

    /** 같은 결제를 알리는 다른 알림 찾기. paymentMethod 가 null 이면 결제수단이 없는 결제와 맞춘다 */
    fun findFirstByChatIdAndSourceAndPaidAtAndAmountAndCurrencyAndPaymentMethod(
        chatId: Long,
        source: LedgerTransactionSource,
        paidAt: ZonedDateTime,
        amount: BigDecimal,
        currency: String,
        paymentMethod: String?,
    ): LedgerTransaction?

    /** 요약 · 결산: [from, to) 의 결제 전부 */
    fun findAllByChatIdAndPaidAtGreaterThanEqualAndPaidAtLessThan(chatId: Long, from: ZonedDateTime, to: ZonedDateTime): List<LedgerTransaction>

    /** 같은 가게 · 같은 금액의 다른 결제 (취소 제외), 최근 것부터. 지난 품목으로 채울 때 쓴다 */
    fun findTop20ByMerchantIdAndAmountAndCurrencyAndCanceledAtIsNullAndIdNotOrderByPaidAtDesc(
        merchantId: Long,
        amount: BigDecimal,
        currency: String,
        id: Long,
    ): List<LedgerTransaction>

    /** 그 가게의 분류 없는 결제 (취소 제외) */
    fun findAllByMerchantIdAndCategoryMajorIsNullAndCanceledAtIsNull(merchantId: Long): List<LedgerTransaction>

    /** 월 결산을 보낼 채팅: 그 기간에 결제가 있는 채팅 */
    @Query("SELECT DISTINCT t.chatId FROM LedgerTransaction t WHERE t.paidAt >= :from AND t.paidAt < :to")
    fun findChatIdsPaidBetween(from: ZonedDateTime, to: ZonedDateTime): List<Long>

    /** 주문내역을 찾아볼 차례인 결제 (취소되지 않은 것) */
    fun findTop20ByChatIdAndOrderLookupAtLessThanEqualAndCanceledAtIsNullOrderByOrderLookupAt(chatId: Long, now: ZonedDateTime): List<LedgerTransaction>

    /** 아직 원화로 환산하지 않은 외화 결제 */
    fun findTop50ByAmountKrwIsNullOrderById(): List<LedgerTransaction>

    /**
     * 취소 알림의 원거래 후보: 같은 금액 · 통화, 아직 취소 안 됨, 취소 시각 이전. 최근 것부터.
     * 가맹점은 주문내역으로 바뀌었을 수 있어서 여기서 거르지 않는다 (PaymentRecorder 가 거른다)
     */
    @Query(
        """
        SELECT t FROM LedgerTransaction t
         WHERE t.chatId = :chatId AND t.amount = :amount AND t.currency = :currency
           AND t.canceledAt IS NULL AND t.paidAt BETWEEN :from AND :to
         ORDER BY t.paidAt DESC
        """,
    )
    fun findCancelTargets(chatId: Long, amount: BigDecimal, currency: String, from: ZonedDateTime, to: ZonedDateTime): List<LedgerTransaction>

    /** 지운 분류의 결제를 다른 분류로 옮긴다. minor 가 null 이면 그 대분류 전체 */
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
