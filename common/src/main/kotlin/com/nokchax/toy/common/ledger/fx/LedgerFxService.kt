package com.nokchax.toy.common.ledger.fx

import com.nokchax.toy.common.domain.ledger.LedgerFxRate
import com.nokchax.toy.common.domain.ledger.LedgerFxRateRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.ZoneId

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

    fun convert(transactionId: Long): Boolean {
        try {
            val target = transactionRepository.findById(transactionId).orElse(null)?.takeIf { it.unconverted } ?: return false
            val rate = rateOf(target.currency, target.paidAt.withZoneSameInstant(SEOUL).toLocalDate())
            transaction.executeWithoutResult { transactionRepository.findById(transactionId).orElseThrow().convert(withFee(rate, properties.feeRate)) }
            log.info { "ledger transaction#$transactionId ${target.currency} → KRW (rate $rate, fee ${properties.feeRate})" }
            return true
        } catch (e: Exception) {
            log.warn { "ledger transaction#$transactionId fx failed: ${e.javaClass.simpleName}: ${e.message}" }
            return false
        }
    }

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

        fun withFee(rate: BigDecimal, feeRate: BigDecimal): BigDecimal = rate.multiply(BigDecimal.ONE + feeRate).setScale(6, RoundingMode.HALF_UP)
    }
}
