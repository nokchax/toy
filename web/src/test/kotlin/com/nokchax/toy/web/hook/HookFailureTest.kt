package com.nokchax.toy.web.hook

import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.ledger.LedgerCleaner
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.tag.LedgerTagService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.math.BigDecimal
import java.time.ZonedDateTime

@SpringBootTest
@ActiveProfiles("test")
class HookFailureTest(
    @Autowired private val ingestService: LedgerIngestService,
    @Autowired private val rawMessageRepository: LedgerRawMessageRepository,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val ledgerCleaner: LedgerCleaner,
) {
    @MockitoBean
    private lateinit var tagService: LedgerTagService

    @BeforeEach
    fun setUp() {
        ledgerCleaner.clear()
    }

    private fun anyTransaction() = any<LedgerTransaction>() ?: LedgerTransaction(100L, null, 0, LedgerTransactionSource.NOTIFICATION, ZonedDateTime.now(), BigDecimal.ONE, LedgerTransaction.KRW, null, 0)

    @Test
    fun `결제를 넣다가 예상 못 한 오류가 나면 결제는 되돌리고 원문은 FAILED 로 남긴다`() {
        `when`(tagService.autoTag(anyTransaction())).thenThrow(IllegalStateException("고장"))

        ingestService.ingestNotification(100L, "card", CARD_SMS)

        val raw = rawMessageRepository.findAll().single()
        assertThat(raw.parseStatus).isEqualTo(LedgerParseStatus.FAILED)
        assertThat(raw.parseError).isEqualTo("IllegalStateException: 고장")
        assertThat(transactionRepository.count()).isZero()
        assertThat(merchantRepository.count()).isZero()
    }
}
