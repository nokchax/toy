package com.nokchax.toy.web.hook

import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawSource
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.ledger.LedgerCleaner
import com.nokchax.toy.common.ledger.ingest.InvalidNotificationException
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.test.context.ActiveProfiles
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class HookDuplicateTest(
    @Autowired private val rawMessageRepository: LedgerRawMessageRepository,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val ingestService: LedgerIngestService,
    @Autowired private val ledgerCleaner: LedgerCleaner,
    @LocalServerPort port: Int,
) {
    private val hook = HookClient(port)

    @BeforeEach
    fun setUp() = ledgerCleaner.clear()

    private fun transactions() = transactionRepository.findAll().sortedBy { it.id }

    private fun shinhanApp(amount: String, merchant: String, cumulative: String) = "[신한카드]\n[신한카드(1234)승인] 홍*동\n- 승인금액: ${amount}원(일시불)\n- 승인일시: 11/29 12:00\n- 가맹점명: $merchant\n- 누적금액: ${cumulative}원\n\n[신한카드 1544-7000]"

    @Test
    fun `같은 결제를 알리는 다른 알림(시각 · 금액 · 결제수단 · 가맹점이 같음)은 결제를 또 만들지 않는다`() {
        hook.post("하나카드\n[Web발신]\n하나0*3*체크승인 김*현 21,000원11/29 17:13 쿠팡이츠", sourceApp = SMS_APP)
        hook.post("하나카드\n[Web발신]\n하나0*3*체크승인 김*현 21,000원11/29 17:13 쿠팡이츠 ", sourceApp = "com.other.sms")
        hook.post(
            "toy / feat/ledger-fx - Claude 완료됨\n배포가 끝났고 외화 환산이 동작합니다. | 결제 | 금액 | 원화 | 분류 | |---|---|---|---| " +
                "| 11-29 17:13 쿠팡이츠 · 하나카드(0*3*) | 21,000원 | 21,000원 | **식비 > 배달** (가마치 통닭) | …",
            sourceApp = "dev.orca.app",
        )
        hook.post("하나카드\n[Web발신]\n하나0*3*체크승인 김*현 3,000원11/29 17:13 쿠팡이츠", sourceApp = SMS_APP)

        assertThat(transactions().map { it.amount.toInt() }).containsExactly(21000, 3000)
        val ignored = rawMessageRepository.findAll().single { it.sender == "com.other.sms" }
        assertThat(ignored.parseStatus).isEqualTo(LedgerParseStatus.IGNORED)
        assertThat(ignored.parseError).contains("같은 결제 알림이 이미 있음")
        assertThat(rawMessageRepository.findAll().single { it.sender == "dev.orca.app" }.parseStatus).isEqualTo(LedgerParseStatus.PENDING)
    }

    @Test
    fun `같은 카드 · 같은 분 · 같은 금액이라도 가맹점이 다르면 다른 결제다`() {
        hook.post(shinhanApp("4,500", "메가커피 역삼점", "100,000"))
        hook.post(shinhanApp("4,500", "김밥천국", "104,500"))

        assertThat(transactions().map { it.amount.toInt() }).containsExactly(4500, 4500)
        assertThat(rawMessageRepository.findAll().map { it.parseStatus }).containsOnly(LedgerParseStatus.PARSED)
    }

    @Test
    fun `같은 가맹점에 같은 분 · 같은 금액으로 두 번 결제해도 누적금액이 다르면 다른 결제다`() {
        hook.post(shinhanApp("4,500", "메가커피 역삼점", "100,000"))
        hook.post(shinhanApp("4,500", "메가커피 역삼점", "104,500"))
        hook.post("[Web발신]\n신한카드(1234)승인 홍*동 4,500원(일시불)11/29 12:00 메가커피 역삼점 누적104,500원", sourceApp = SMS_APP)

        assertThat(transactions().map { it.amount.toInt() }).containsExactly(4500, 4500)
        assertThat(rawMessageRepository.findAll().single { it.sender == SMS_APP }.parseError).contains("같은 결제 알림이 이미 있음")
    }

    @Test
    fun `삼성페이 알림과 카드 문자가 같은 결제를 알리면 하나만 남기고, 결제수단은 문자에서 채우며, 다시 처리해도 하나다`() {
        val now = ZonedDateTime.now(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MM/dd HH:mm"))
        fun sms(amount: String) = "하나카드\n[Web발신]\n하나0*3*체크승인 김*현 ${amount}원$now 순김밥"

        hook.post("₩4,000 결제 완료\n순김밥", sourceApp = SAMSUNG_PAY)
        hook.post(sms("4,000"), sourceApp = SMS_APP)
        assertThat(transactions().map { it.amount.toInt() to it.paymentMethod }).containsExactly(4000 to "하나카드(0*3*)")
        assertThat(rawMessageRepository.findAll().single { it.sender == SMS_APP }.parseError).contains("다른 앱이 알린 같은 결제", "결제수단을 채움")
        ingestService.reprocess(100L)
        assertThat(transactions()).hasSize(1)

        ledgerCleaner.clear()
        hook.post(sms("4,000"), sourceApp = SMS_APP)
        hook.post("₩4,000 결제 완료\n순 김밥", sourceApp = SAMSUNG_PAY)
        hook.post("₩4,500 결제 완료\n순김밥", sourceApp = SAMSUNG_PAY)
        assertThat(transactions().map { it.amount.toInt() }).containsExactly(4000, 4500)
    }

    @Test
    fun `같은 앱의 같은 알림은 한 번만 저장한다`() {
        hook.post(CARD_SMS)

        assertThat(hook.post(CARD_SMS).body()).contains("duplicate")
        assertThat(hook.post(CARD_SMS, sourceApp = "kakao").body()).contains("saved")
        assertThat(rawMessageRepository.count()).isEqualTo(2)
    }

    @Test
    fun `날짜 없는 같은 글자의 알림이 다른 날 다시 오면 새 원문으로 저장하고 결제도 따로 만든다`() {
        val body = "₩4,000 결제 완료\n순김밥"
        val weekAgo = ZonedDateTime.now(ZoneId.of("Asia/Seoul")).minusDays(7).withSecond(0).withNano(0)
        ingestService.addRawMessage(100L, SAMSUNG_PAY, body, weekAgo.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")))

        val response = hook.post(body, sourceApp = SAMSUNG_PAY)

        assertThat(response.body()).contains("saved")
        assertThat(rawMessageRepository.findAll().map { it.parseStatus }).containsExactly(LedgerParseStatus.PARSED, LedgerParseStatus.PARSED)
        val (old, new) = transactions()
        assertThat(old.paidAt.toInstant()).isEqualTo(weekAgo.toInstant())
        assertThat(new.paidAt.toLocalDate()).isAfter(old.paidAt.toLocalDate())
        assertThat(listOf(old, new).map { it.amount.toInt() }).containsExactly(4000, 4000)
    }

    @Test
    fun `손으로 넣는 원문도 받은 시각이 가까운 같은 알림만 중복으로 보고, 다른 날이면 저장한다`() {
        val body = "₩4,000 결제 완료\n순김밥"
        val at = ZonedDateTime.now(ZoneId.of("Asia/Seoul")).minusDays(3)
        fun add(time: ZonedDateTime) = ingestService.addRawMessage(100L, SAMSUNG_PAY, body, time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")))

        add(at)
        assertThatThrownBy { add(at.plusMinutes(1)) }.isInstanceOf(InvalidNotificationException::class.java)
        add(at.plusDays(1))

        assertThat(rawMessageRepository.count()).isEqualTo(2)
        assertThat(transactions()).hasSize(2)
    }

    @Test
    fun `같은 10분 칸에 같은 알림이 동시에 들어오면 DB 가 하나만 받는다`() {
        val at = ZonedDateTime.now(ZoneId.systemDefault()).withMinute(0).withSecond(1)
        fun raw(time: ZonedDateTime) = LedgerRawMessage(100L, LedgerRawSource.NOTIFICATION, "app", "같은 알림", "same-hash", time)
        rawMessageRepository.save(raw(at))

        assertThatThrownBy { rawMessageRepository.save(raw(at.plusMinutes(9))) }.isInstanceOf(DataIntegrityViolationException::class.java)
        rawMessageRepository.save(raw(at.plusMinutes(10)))
        assertThat(rawMessageRepository.count()).isEqualTo(2)
    }

    companion object {
        private const val SMS_APP = "com.samsung.android.messaging"
        private const val SAMSUNG_PAY = "com.samsung.android.spay"
    }
}
