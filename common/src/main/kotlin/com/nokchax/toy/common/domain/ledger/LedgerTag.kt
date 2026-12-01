package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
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
        require(!endsOn.isBefore(startsOn)) { "기간 끝이 시작보다 앞이다: $startsOn ~ $endsOn" }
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
