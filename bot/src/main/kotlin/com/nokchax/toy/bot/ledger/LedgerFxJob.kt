package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.ledger.FxTask
import com.nokchax.toy.common.ledger.LedgerFxService
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.LocalDate
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@ConfigurationProperties("toy.ledger.fx")
data class LedgerFxProperties(
    /** 기준 환율 API (유럽중앙은행 기준 환율, 키 없음). 통화와 날짜만 보낸다 */
    val baseUrl: String = "https://api.frankfurter.dev/v1",
    /** 카드 해외 수수료. 0.015 = 1.5%. 0 이면 기준 환율 그대로 */
    val feeRate: BigDecimal = BigDecimal.ZERO,
)

/** 결제일의 기준 환율 (외화 1 단위 = 원). 주말 · 휴일이면 직전 영업일 */
interface FxRateClient {
    fun rate(currency: String, date: LocalDate): FxRate
}

data class FxRate(
    val rate: BigDecimal,
    /** 환율이 고시된 날짜 */
    val date: LocalDate,
)

@Component
class FrankfurterFxRateClient(
    private val properties: LedgerFxProperties,
) : FxRateClient {
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()

    override fun rate(currency: String, date: LocalDate): FxRate {
        val request = HttpRequest.newBuilder(URI("${properties.baseUrl}/$date?base=$currency&symbols=KRW"))
            .timeout(Duration.ofSeconds(15))
            .GET()
            .build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofString())
        check(response.statusCode() == 200) { "환율 API ${response.statusCode()}: ${response.body().take(200)}" }

        // {"amount":1.0,"base":"USD","date":"2026-11-27","rates":{"KRW":1334.9}}
        val body = response.body()
        val rate = KRW_RATE.find(body)?.groupValues?.get(1) ?: error("환율 응답에 KRW 가 없음: ${body.take(200)}")
        val rateDate = DATE.find(body)?.groupValues?.get(1)?.let { LocalDate.parse(it) } ?: date
        return FxRate(BigDecimal(rate), rateDate)
    }

    companion object {
        private val KRW_RATE = Regex(""""KRW"\s*:\s*([0-9]+(?:\.[0-9]+)?)""")
        private val DATE = Regex(""""date"\s*:\s*"(\d{4}-\d{2}-\d{2})"""")
    }
}

/**
 * 외화 결제를 결제일 환율로 원화 환산한다. 결제는 external 이 만들므로 주기적으로 훑는다.
 * 같은 날짜 환율은 DB 에 저장해 두고 다시 묻지 않는다. 실패하면 다음 주기에 다시 한다.
 */
@Component
class LedgerFxJob(
    private val fxService: LedgerFxService,
    private val rateClient: FxRateClient,
    private val properties: LedgerFxProperties,
) {
    private val log = KotlinLogging.logger {}
    private val lock = ReentrantLock()

    @Scheduled(fixedDelayString = "\${toy.ledger.fx-interval:1m}")
    fun sweep() {
        convertPending()
    }

    /** 환산한 결제 수 */
    fun convertPending(): Int = lock.withLock { fxService.pending().count { convert(it) } }

    private fun convert(task: FxTask): Boolean = try {
        val rate = fxService.cachedRate(task.currency, task.date) ?: rateClient.rate(task.currency, task.date).also {
            fxService.saveRate(task.currency, task.date, it.date, it.rate)
        }.rate
        fxService.convert(task.transactionId, rate, properties.feeRate)
        log.info { "ledger transaction#${task.transactionId} ${task.currency} → KRW (rate $rate, fee ${properties.feeRate})" }
        true
    } catch (e: Exception) {
        log.warn { "ledger transaction#${task.transactionId} fx failed: ${e.javaClass.simpleName}: ${e.message}" }
        false
    }
}
