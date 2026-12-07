package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import java.math.BigDecimal
import java.time.LocalDate

/** 날짜별 환율 (외화 1 단위 = 원). 결제일로 요청하고, 주말 · 휴일이면 직전 영업일 환율이 들어간다 */
@Entity
@Table(name = "ledger_fx_rates")
class LedgerFxRate(
    @Column(nullable = false, length = 3)
    val currency: String,

    @Column(nullable = false)
    val rateDate: LocalDate,

    @Column(nullable = false)
    val sourceDate: LocalDate,

    @Column(nullable = false, precision = 18, scale = 6)
    val rate: BigDecimal,
) : BaseEntity()

interface LedgerFxRateRepository : JpaRepository<LedgerFxRate, Long> {
    fun findByCurrencyAndRateDate(currency: String, rateDate: LocalDate): LedgerFxRate?
}
