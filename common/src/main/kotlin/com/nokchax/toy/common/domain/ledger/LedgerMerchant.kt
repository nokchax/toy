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

/** 가맹점. 알림에 처음 찍힐 때 자동으로 생긴다 */
@Entity
@Table(name = "ledger_merchants")
class LedgerMerchant(
    @Column(nullable = false)
    val chatId: Long,

    /** 알림에 찍힌 이름 그대로 */
    @Column(nullable = false, length = RAW_NAME_LENGTH)
    val rawName: String,

    displayName: String,
) : BaseEntity() {
    /** 묶어 볼 이름 (스타벅스강남점 → 스타벅스). 지금은 rawName 과 같다 */
    @Column(nullable = false, length = DISPLAY_NAME_LENGTH)
    var displayName: String = displayName
        protected set

    /** 이 가맹점의 결제를 물을지 */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    var askPolicy: LedgerAskPolicy = LedgerAskPolicy.ASK
        protected set

    val asks: Boolean get() = askPolicy == LedgerAskPolicy.ASK

    fun neverAsk() {
        askPolicy = LedgerAskPolicy.NEVER
    }

    /** 은행 출금 알림의 받는 쪽이 이 가맹점이면 결제로 넣는다 (전세대출 이자, 월세 등). 아니면 출금은 원문만 남긴다 */
    @Column(nullable = false, length = 5)
    var recordWithdrawals: Boolean = false
        protected set

    /** 출금을 기록할 상대로 정한다: 보여 줄 이름 · 분류를 정하고, 늘 같은 지출이라 묻지 않는다 */
    fun recordWithdrawals(name: String, category: Category) {
        recordWithdrawals = true
        displayName = name
        remember(category)
        neverAsk()
    }

    fun stopRecordingWithdrawals() {
        recordWithdrawals = false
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

interface LedgerMerchantRepository : JpaRepository<LedgerMerchant, Long> {
    fun findByChatIdAndRawName(chatId: Long, rawName: String): LedgerMerchant?

    /** 출금을 결제로 넣는 상대 (LedgerWithdrawalService) */
    fun findAllByChatIdAndRecordWithdrawalsOrderById(chatId: Long, recordWithdrawals: Boolean): List<LedgerMerchant>

    /**
     * 분류를 추정할 가게: 기억한 분류가 없고 아직 추정하지 않았는데, 분류 없는 결제가 있고 그 결제를 더 물을 일이 없다
     * (질문이 없거나 = 안 묻는 가게, 건너뜀 · 취소)
     */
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

    /** 지운 분류를 기억한 가게를 다른 분류로 옮긴다. minor 가 null 이면 그 대분류 전체 */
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
