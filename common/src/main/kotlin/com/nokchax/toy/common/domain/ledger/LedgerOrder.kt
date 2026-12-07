package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import com.nokchax.toy.common.function.ellipsis
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import java.math.BigDecimal
import java.time.ZonedDateTime

/** 주문내역에서 가져와 카드 결제와 맞춘 주문 (7단계). 배송지 · 연락처 같은 개인정보는 저장하지 않는다 */
@Entity
@Table(name = "ledger_orders")
class LedgerOrder(
    @Column(nullable = false)
    val chatId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    val source: LedgerOrderSource,

    @Column(nullable = false, length = EXTERNAL_ID_LENGTH)
    val externalId: String,

    merchantName: String,

    summary: String,

    @Column(nullable = false, precision = 15, scale = 2)
    val amount: BigDecimal,

    @Column(nullable = false)
    val paidAt: ZonedDateTime,

    @Column(nullable = false, unique = true)
    val transactionId: Long,
) : BaseEntity() {
    @Column(nullable = false, length = MERCHANT_LENGTH)
    val merchantName: String = merchantName.ellipsis(MERCHANT_LENGTH)

    @Column(nullable = false, length = SUMMARY_LENGTH)
    val summary: String = summary.ellipsis(SUMMARY_LENGTH)

    companion object {
        const val EXTERNAL_ID_LENGTH = 64
        const val MERCHANT_LENGTH = 255
        const val SUMMARY_LENGTH = 1000
    }
}

enum class LedgerOrderSource {
    NAVERPAY,
}

interface LedgerOrderRepository : JpaRepository<LedgerOrder, Long> {
    /** 이미 결제와 맞춘 주문 id (다시 맞추지 않는다) */
    @Query("SELECT o.externalId FROM LedgerOrder o WHERE o.chatId = :chatId AND o.source = :source AND o.externalId IN :externalIds")
    fun findUsedExternalIds(chatId: Long, source: LedgerOrderSource, externalIds: Collection<String>): List<String>

    fun findByTransactionId(transactionId: Long): LedgerOrder?
}
