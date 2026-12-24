package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import com.nokchax.toy.common.function.ellipsis
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import org.springframework.data.domain.Limit
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.ZonedDateTime

@Entity
@Table(name = "ledger_merchants")
class LedgerMerchant(
    @Column(nullable = false)
    val chatId: Long,

    @Column(nullable = false, length = RAW_NAME_LENGTH)
    val rawName: String,

    displayName: String,
) : BaseEntity() {
    @Column(nullable = false, length = DISPLAY_NAME_LENGTH)
    var displayName: String = displayName
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    var askPolicy: LedgerAskPolicy = LedgerAskPolicy.ASK
        protected set

    val asks: Boolean get() = askPolicy == LedgerAskPolicy.ASK

    fun neverAsk() {
        askPolicy = LedgerAskPolicy.NEVER
    }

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

        /** 가맹점을 모르는 결제에 보여 주는 이름 */
        const val UNKNOWN_NAME = "(가맹점 모름)"
    }
}

enum class LedgerAskPolicy {
    ASK,
    NEVER,
}

interface LedgerMerchantRepository : JpaRepository<LedgerMerchant, Long> {
    fun findByChatIdAndRawName(chatId: Long, rawName: String): LedgerMerchant?

    fun findAllByChatIdAndRecordWithdrawalsOrderById(chatId: Long, recordWithdrawals: Boolean): List<LedgerMerchant>

    @Query(
        """
        SELECT DISTINCT m FROM LedgerMerchant m, LedgerTransaction t
         WHERE t.merchantId = m.id AND m.categoryMajor IS NULL AND m.categoryGuessedAt IS NULL
           AND t.categoryMajor IS NULL AND t.canceledAt IS NULL
           AND NOT EXISTS (
               SELECT q.id FROM LedgerQuestion q WHERE q.transactionId = t.id
                  AND q.status IN (com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus.WAITING,
                                   com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus.ASKED,
                                   com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus.ANSWERED))
         ORDER BY m.id
        """,
    )
    fun findGuessTargets(limit: Limit): List<LedgerMerchant>

    @Modifying
    @Query(
        """
        UPDATE LedgerMerchant m SET m.categoryMajor = :toMajor, m.categoryMinor = :toMinor
         WHERE m.chatId = :chatId AND m.categoryMajor = :major AND (:minor IS NULL OR m.categoryMinor = :minor)
        """,
    )
    fun moveCategory(chatId: Long, major: String, minor: String?, toMajor: String, toMinor: String?): Int
}

fun LedgerMerchantRepository.findOrCreate(chatId: Long, name: String): LedgerMerchant {
    val rawName = name.ellipsis(LedgerMerchant.RAW_NAME_LENGTH)
    return findByChatIdAndRawName(chatId, rawName) ?: save(LedgerMerchant(chatId, rawName, rawName.ellipsis(LedgerMerchant.DISPLAY_NAME_LENGTH)))
}

fun LedgerMerchantRepository.findOf(transaction: LedgerTransaction): LedgerMerchant? = transaction.merchantId?.let { findById(it).orElse(null) }

/** 가맹점 id → 보여 주는 이름 */
fun LedgerMerchantRepository.displayNamesOf(transactions: List<LedgerTransaction>): Map<Long, String> = findAllById(transactions.mapNotNull { it.merchantId }.toSet()).associate { it.id to it.displayName }
