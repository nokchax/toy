package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import com.nokchax.toy.common.exception.botError
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.LocalDate

/** 결제를 분류와 상관없이 묶는 태그 ("공주여행"). 기간이 있으면 그 기간 결제에 자동으로 붙는다 */
@Entity
@Table(name = "ledger_tags")
class LedgerTag(
    @Column(nullable = false)
    val chatId: Long,

    @Column(nullable = false, length = NAME_LENGTH)
    val name: String,
) : BaseEntity() {

    var startsOn: LocalDate? = null
        protected set

    /** 기간 마지막 날 (포함) */
    var endsOn: LocalDate? = null
        protected set

    fun changePeriod(startsOn: LocalDate, endsOn: LocalDate) {
        if (endsOn.isBefore(startsOn)) botError("기간 끝이 시작보다 앞이다옹: $startsOn ~ $endsOn")
        this.startsOn = startsOn
        this.endsOn = endsOn
    }

    fun covers(date: LocalDate): Boolean {
        val start = startsOn ?: return false
        val end = endsOn ?: return false
        return !date.isBefore(start) && !date.isAfter(end)
    }

    companion object {
        const val NAME_LENGTH = 32
    }
}

/** 결제 ↔ 태그 */
@Entity
@Table(name = "ledger_transaction_tags")
class LedgerTransactionTag(
    @Column(nullable = false)
    val transactionId: Long,

    @Column(nullable = false)
    val tagId: Long,
) : BaseEntity()

interface LedgerTagRepository : JpaRepository<LedgerTag, Long> {
    fun findByChatIdAndName(chatId: Long, name: String): LedgerTag?

    fun findAllByChatIdOrderByIdDesc(chatId: Long): List<LedgerTag>

    /** 그날을 기간에 넣은 태그 (새 결제에 자동으로 붙인다) */
    fun findAllByChatIdAndStartsOnLessThanEqualAndEndsOnGreaterThanEqual(chatId: Long, startsOn: LocalDate, endsOn: LocalDate): List<LedgerTag>
}

interface LedgerTransactionTagRepository : JpaRepository<LedgerTransactionTag, Long> {
    fun findAllByTagId(tagId: Long): List<LedgerTransactionTag>

    fun findAllByTagIdIn(tagIds: Collection<Long>): List<LedgerTransactionTag>

    fun findAllByTransactionIdIn(transactionIds: Collection<Long>): List<LedgerTransactionTag>

    fun existsByTagIdAndTransactionId(tagId: Long, transactionId: Long): Boolean

    @Modifying
    @Query("DELETE FROM LedgerTransactionTag t WHERE t.tagId = :tagId AND t.transactionId = :transactionId")
    fun deleteLink(tagId: Long, transactionId: Long): Int

    @Modifying
    @Query("DELETE FROM LedgerTransactionTag t WHERE t.tagId = :tagId")
    fun deleteAllByTagId(tagId: Long): Int

    @Modifying
    @Query("DELETE FROM LedgerTransactionTag t WHERE t.transactionId = :transactionId")
    fun deleteAllByTransactionId(transactionId: Long): Int
}
