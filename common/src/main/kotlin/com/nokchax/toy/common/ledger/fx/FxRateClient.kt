package com.nokchax.toy.common.ledger.fx

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.LocalDate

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

/**
 * Frankfurter 기준 환율 API. JDK HttpClient 만 써서 common 에 새 의존성을 만들지 않는다.
 * 결제를 받을 때(external) 바로 환산하려고 common 에 둔다 (docs/ledger-plan.md "외화 환산").
 */
@Component
class FrankfurterFxRateClient(
    private val properties: LedgerFxProperties,
) : FxRateClient {
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()

    override fun rate(currency: String, date: LocalDate): FxRate {
        val request = HttpRequest.newBuilder(URI("${properties.baseUrl}/$date?base=$currency&symbols=KRW"))
            .timeout(Duration.ofSeconds(10))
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
