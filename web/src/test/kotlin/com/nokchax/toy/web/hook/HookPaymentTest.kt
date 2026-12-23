package com.nokchax.toy.web.hook

import com.nokchax.toy.common.domain.ledger.LedgerCategoryRepository
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawSource
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.ledger.LedgerCleaner
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.ingest.RawMessageProcessor
import com.nokchax.toy.common.ledger.withdrawal.LedgerWithdrawalService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.ActiveProfiles
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class HookPaymentTest(
    @Autowired private val rawMessageRepository: LedgerRawMessageRepository,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val categoryRepository: LedgerCategoryRepository,
    @Autowired private val categoryService: LedgerCategoryService,
    @Autowired private val ingestService: LedgerIngestService,
    @Autowired private val withdrawalService: LedgerWithdrawalService,
    @Autowired private val ledgerCleaner: LedgerCleaner,
    @LocalServerPort port: Int,
) {
    private val hook = HookClient(port)

    @BeforeEach
    fun setUp() {
        ledgerCleaner.clear()
        categoryRepository.deleteAll()
    }

    private fun transactions() = transactionRepository.findAll().sortedBy { it.id }

    @Test
    fun `받은 결제 알림은 바로 파싱해서 가맹점과 결제를 만든다`() {
        hook.post(CARD_SMS)

        val payment = transactions().single()
        assertThat(payment.amount).isEqualByComparingTo("12500")
        assertThat(payment.currency).isEqualTo("KRW")
        assertThat(payment.paymentMethod).isEqualTo("신한카드(1234)")
        assertThat(payment.rawMessageId).isEqualTo(rawMessageRepository.findAll().single().id)
        assertThat(merchantRepository.findAll().single().rawName).isEqualTo("스타벅스강남점")

        hook.post(CARD_SMS.replace("12,500원", "6,000원"))
        assertThat(merchantRepository.count()).isEqualTo(1)
        assertThat(transactions()).hasSize(2)
    }

    @Test
    fun `취소 알림은 원거래에 취소 시각을 찍고, 원거래가 없으면 음수로 넣는다`() {
        hook.post(CARD_SMS)
        hook.post("[Web발신]\n신한카드(1234)승인취소 홍*동 12,500원 11/29 13:00 스타벅스강남점")

        val original = transactions().single()
        assertThat(original.canceledAt).isNotNull()

        hook.post("[Web발신]\n신한카드(1234)승인취소 홍*동 3,000원 11/29 13:10 편의점")
        assertThat(transactions().last().amount).isEqualByComparingTo("-3000")
    }

    @Test
    fun `결제가 아닌 알림은 IGNORED, 맞는 템플릿이 없는 결제 알림은 PENDING 으로 원문만 남긴다 (새 형식 확인 대기)`() {
        hook.post("(광고)신한카드 결제하면 최대 10,000원 할인!")
        hook.post("신한카드 승인 완료")

        val byStatus = rawMessageRepository.findAll().associate { it.parseStatus to it.parseError }
        assertThat(byStatus).containsEntry(LedgerParseStatus.IGNORED, "광고").containsEntry(LedgerParseStatus.PENDING, RawMessageProcessor.AWAIT_TEMPLATE)
        assertThat(transactions()).isEmpty()
    }

    @Test
    fun `다시 처리하면 PENDING 원문도 결제가 되고, 이미 결제가 된 원문은 건드리지 않는다`() {
        hook.post(CARD_SMS)
        rawMessageRepository.save(
            LedgerRawMessage(100L, LedgerRawSource.NOTIFICATION, "test", "삼성카드(5678)승인 홍*동 9,900원 11/29 08:00 김밥천국", "h-1", ZonedDateTime.now()),
        )

        val result = ingestService.reprocess(100L)

        assertThat(result.processed).isEqualTo(1)
        assertThat(result.parsed).isEqualTo(1)
        assertThat(transactions().map { it.amount.toInt() }).containsExactly(12500, 9900)
    }

    @Test
    fun `출금 알림은 정한 상대만 묻지 않고 정한 이름 · 분류로 결제가 되고, 나머지 출금은 원문만 남는다`() {
        val now = ZonedDateTime.now(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MM.dd HH:mm"))
        fun withdrawal(amount: String, to: String) = "출금\n${amount}원 $to 입출금(1234)\r\n$now"
        val bank = "com.shinhan.sbanking"

        hook.post(withdrawal("400,000", "홍길동"), sourceApp = bank)
        assertThat(transactions()).isEmpty()
        assertThat(rawMessageRepository.findAll().single().parseError).contains("결제로 넣는 상대가 아님: 홍길동")

        categoryService.add(100L, "주거/통신", "월세")
        withdrawalService.add(100L, "홍길동", "월세", "주거/통신 > 월세")
        assertThat(ingestService.reprocess(100L).parsed).isEqualTo(1)
        hook.post(withdrawal("30,000", "김철수"), sourceApp = bank)

        val rent = transactions().single()
        assertThat(rent.amount).isEqualByComparingTo("400000")
        assertThat(rent.paymentMethod).isEqualTo("입출금(1234)")
        assertThat(rent.category?.label).isEqualTo("주거/통신 > 월세")
        assertThat(merchantRepository.findById(rent.merchantId!!).orElseThrow().displayName).isEqualTo("월세")
        assertThat(questionRepository.count()).isZero()

        assertThat(withdrawalService.list(100L).map { it.counterparty to it.name }).containsExactly("홍길동" to "월세")
        withdrawalService.remove(100L, "홍길동")
        assertThat(withdrawalService.list(100L)).isEmpty()
    }
}
