package com.nokchax.toy.web.web

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.ledger.LedgerCleaner
import com.nokchax.toy.web.body
import com.nokchax.toy.web.getAsOwner
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import java.math.BigDecimal
import java.time.ZonedDateTime

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LedgerPastMonthTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val ledgerCleaner: LedgerCleaner,
    @Autowired private val toyProperties: ToyProperties,
) {
    @BeforeEach
    @AfterEach
    fun clear() = ledgerCleaner.clear()

    @Test
    fun `뒤에 결제가 많이 쌓여도 지난달 목록은 그 달의 결제를 모두 최근 것부터 보여 준다`() {
        pay("시월 마지막 가게", "2026-10-31T23:59:00+09:00[Asia/Seoul]")
        pay("십일월 첫 가게", "2026-11-01T00:00:00+09:00[Asia/Seoul]")
        pay("십일월 마지막 가게", "2026-11-30T23:59:00+09:00[Asia/Seoul]")
        pay("십이월 가게", "2026-12-01T00:00:00+09:00[Asia/Seoul]", count = MANY)

        val body = mockMvc.getAsOwner("/ledger?month=2026-11").body()

        assertThat(body).containsSubsequence("십일월 마지막 가게", "십일월 첫 가게").doesNotContain("시월 마지막 가게", "십이월 가게")
    }

    private fun pay(merchantName: String, paidAt: String, count: Int = 1) {
        val merchant = merchantRepository.save(LedgerMerchant(toyProperties.ownerChatId, merchantName, merchantName))
        val payments = List(count) {
            LedgerTransaction(toyProperties.ownerChatId, null, merchant.id, LedgerTransactionSource.MANUAL, ZonedDateTime.parse(paidAt), BigDecimal("1000"), LedgerTransaction.KRW, null, 0)
        }
        transactionRepository.saveAll(payments)
    }

    companion object {
        /** 최근 결제 조회가 한 번에 읽는 500건보다 많게 */
        private const val MANY = 501
    }
}
