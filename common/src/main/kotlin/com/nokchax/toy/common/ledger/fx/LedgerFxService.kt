package com.nokchax.toy.common.ledger.fx

import com.nokchax.toy.common.domain.ledger.LedgerFxRate
import com.nokchax.toy.common.domain.ledger.LedgerFxRateRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.ZoneId

/**
 * 외화 결제의 원화 환산. 결제를 받을 때 바로 환산하고(LedgerIngestService),
 * 환율 API 가 실패해 비어 있는 것은 bot 이 가끔 다시 한다 (LedgerFxJob).
 * 같은 날짜 환율은 저장해 두고 다시 묻지 않는다. 환율 조회는 DB 트랜잭션 밖에서 한다.
 */
@Service
class LedgerFxService(
    private val transactionRepository: LedgerTransactionRepository,
    private val rateRepository: LedgerFxRateRepository,
    private val rateClient: FxRateClient,
    private val properties: LedgerFxProperties,
    transactionManager: PlatformTransactionManager,
) {
    private val log = KotlinLogging.logger {}
    private val transaction = TransactionTemplate(transactionManager)

    /** 외화이고 아직 환산 안 했으면 환산한다. 성공하면 true. 실패해도 예외를 던지지 않는다 (나중에 다시) */
    fun convert(transactionId: Long): Boolean = try {
        val target = transactionRepository.findById(transactionId).orElse(null)
        if (target == null || target.amountKrw != null || target.currency == LedgerTransaction.KRW) {
            false
        } else {
            val date = target.paidAt.withZoneSameInstant(SEOUL).toLocalDate()
            val rate = rateOf(target.currency, date)
            transaction.executeWithoutResult { transactionRepository.findById(transactionId).orElseThrow().convert(withFee(rate, properties.feeRate)) }
            log.info { "ledger transaction#$transactionId ${target.currency} → KRW (rate $rate, fee ${properties.feeRate})" }
            true
        }
    } catch (e: Exception) {
        log.warn { "ledger transaction#$transactionId fx failed: ${e.javaClass.simpleName}: ${e.message}" }
        false
    }

    /** 환산 안 된 외화 결제를 다시 환산한다. 환산한 수 */
    fun convertPending(): Int = transactionRepository.findTop50ByAmountKrwIsNullOrderById().count { convert(it.id) }

    private fun rateOf(currency: String, date: LocalDate): BigDecimal {
        rateRepository.findByCurrencyAndRateDate(currency, date)?.let { return it.rate }
        val fetched = rateClient.rate(currency, date)
        transaction.executeWithoutResult {
            if (rateRepository.findByCurrencyAndRateDate(currency, date) == null) {
                rateRepository.save(LedgerFxRate(currency, date, fetched.date, fetched.rate))
            }
        }
        return fetched.rate
    }

    companion object {
        private val SEOUL = ZoneId.of("Asia/Seoul")

        /** 기준 환율에 카드 해외 수수료(0.015 = 1.5%)를 더한 환율 */
        fun withFee(rate: BigDecimal, feeRate: BigDecimal): BigDecimal = rate.multiply(BigDecimal.ONE + feeRate).setScale(6, RoundingMode.HALF_UP)
    }
}
