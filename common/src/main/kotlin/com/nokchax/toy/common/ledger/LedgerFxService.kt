package com.nokchax.toy.common.ledger

import com.nokchax.toy.common.domain.ledger.LedgerFxRate
import com.nokchax.toy.common.domain.ledger.LedgerFxRateRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.ZoneId

/**
 * 외화 결제의 원화 환산. 환율을 받아오는 건 bot 이 하고(외부 호출은 bot 에서만), 여기는 저장 · 계산만 한다.
 */
@Service
class LedgerFxService(
    private val transactionRepository: LedgerTransactionRepository,
    private val rateRepository: LedgerFxRateRepository,
) {

    /** 환산할 외화 결제: (결제 id, 통화, 결제일) */
    @Transactional(readOnly = true)
    fun pending(): List<FxTask> = transactionRepository.findTop50ByAmountKrwIsNullOrderById()
        .map { FxTask(it.id, it.currency, it.paidAt.withZoneSameInstant(SEOUL).toLocalDate()) }

    /** 저장해 둔 환율. 없으면 null (bot 이 받아와서 saveRate) */
    @Transactional(readOnly = true)
    fun cachedRate(currency: String, date: LocalDate): BigDecimal? = rateRepository.findByCurrencyAndRateDate(currency, date)?.rate

    @Transactional
    fun saveRate(currency: String, date: LocalDate, sourceDate: LocalDate, rate: BigDecimal) {
        if (rateRepository.findByCurrencyAndRateDate(currency, date) == null) {
            rateRepository.save(LedgerFxRate(currency, date, sourceDate, rate))
        }
    }

    /** 환율에 카드 해외 수수료(feeRate, 0.015 = 1.5%)를 더해 환산한다 */
    @Transactional
    fun convert(transactionId: Long, rate: BigDecimal, feeRate: BigDecimal) {
        val withFee = rate.multiply(BigDecimal.ONE + feeRate).setScale(6, RoundingMode.HALF_UP)
        transactionRepository.findById(transactionId).orElseThrow().convert(withFee)
    }

    companion object {
        private val SEOUL = ZoneId.of("Asia/Seoul")
    }
}

data class FxTask(
    val transactionId: Long,
    val currency: String,
    val date: LocalDate,
)
