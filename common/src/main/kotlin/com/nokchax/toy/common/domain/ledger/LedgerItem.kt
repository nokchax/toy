package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.math.BigDecimal

@Entity
@Table(name = "ledger_items")
class LedgerItem(
    @Column(nullable = false)
    val transactionId: Long,

    @Column(nullable = false, length = NAME_LENGTH)
    val name: String,

    @Column(nullable = false)
    val quantity: Int,

    @Column(precision = 15, scale = 2)
    val amount: BigDecimal?,

    categoryMajor: String,
    categoryMinor: String?,

    @Column(length = MEMO_LENGTH)
    val memo: String?,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    val source: LedgerItemSource,
) : BaseEntity() {
    @Column(nullable = false, length = LedgerCategoryEntry.NAME_LENGTH)
    var categoryMajor: String = categoryMajor
        protected set

    @Column(length = LedgerCategoryEntry.NAME_LENGTH)
    var categoryMinor: String? = categoryMinor
        protected set

    val category: Category get() = Category(categoryMajor, categoryMinor)

    fun categorize(category: Category) {
        categoryMajor = category.major
        categoryMinor = category.minor
    }

    companion object {
        const val NAME_LENGTH = 255
        const val MEMO_LENGTH = 255
    }
}

enum class LedgerItemSource {
    ANSWER,
    MANUAL,

    // 묻지 않고 같은 가게 · 같은 금액의 지난 결제 품목을 그대로 씀
    HISTORY,
}

interface LedgerItemRepository : JpaRepository<LedgerItem, Long> {
    @Modifying
    @Query(
        """
        UPDATE LedgerItem i SET i.categoryMajor = :toMajor, i.categoryMinor = :toMinor
         WHERE i.categoryMajor = :major AND (:minor IS NULL OR i.categoryMinor = :minor)
           AND i.transactionId IN (SELECT t.id FROM LedgerTransaction t WHERE t.chatId = :chatId)
        """,
    )
    fun moveCategory(chatId: Long, major: String, minor: String?, toMajor: String, toMinor: String?): Int

    fun findAllByTransactionIdInOrderById(transactionIds: Collection<Long>): List<LedgerItem>

    @Modifying
    @Query("DELETE FROM LedgerItem i WHERE i.transactionId = :transactionId")
    fun deleteAllByTransactionId(transactionId: Long): Int
}
