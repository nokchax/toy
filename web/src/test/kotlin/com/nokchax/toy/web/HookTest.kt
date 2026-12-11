package com.nokchax.toy.web

import com.nokchax.toy.common.domain.ledger.LedgerCategoryRepository
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawSource
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import com.nokchax.toy.common.ledger.ingest.InvalidNotificationException
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.template.LedgerTemplateService
import com.nokchax.toy.common.ledger.withdrawal.LedgerWithdrawalService
import com.nokchax.toy.web.hook.HookRateLimiter
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.test.context.ActiveProfiles
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class HookTest(
    @Autowired private val repository: LedgerRawMessageRepository,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val ingestService: LedgerIngestService,
    @Autowired private val withdrawalService: LedgerWithdrawalService,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val categoryRepository: LedgerCategoryRepository,
    @Autowired private val categoryService: LedgerCategoryService,
    @Autowired private val templateService: LedgerTemplateService,
) {
    @LocalServerPort
    private var port: Int = 0

    private val client = HttpClient.newHttpClient()

    private val sample = "[Web발신]\n신한카드(1234)승인 홍*동 12,500원(일시불)11/29 12:34 스타벅스강남점 누적1,234,567원"

    private val refundNotice = """
        신한카드
        [신한카드]모두의카드 (K-패스) 환급금 안내

        ◆ 2026.11월 K-패스 환급금 39,840원
        - 신용카드 : 결제계좌 입금
        - 체크카드 : 대표계좌 입금

        ▶카드 재발급 · 변경 시 반드시 K-패스 앱(MY카드)에서 카드정보를 변경해주세요.
        ▶등록되지 않은 카드로 이용하신 교통요금은 환급 대상에서 제외됩니다.

        * K-패스 이용안내 : 신한카드 홈페
    """.trimIndent()

    private fun post(body: String, key: String? = "hook-key", sourceApp: String? = "com.shcard.smartpay"): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI("http://localhost:$port/hook/notifications"))
            .header("Content-Type", "text/plain")
            .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray(Charsets.UTF_8)))
        key?.let { request.header("Authorization", "Bearer $it") }
        sourceApp?.let { request.header("X-Source-App", it) }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    @BeforeEach
    fun clean() {
        questionRepository.deleteAll()
        transactionRepository.deleteAll()
        merchantRepository.deleteAll()
        repository.deleteAll()
        categoryRepository.deleteAll()
    }

    private fun transactions() = transactionRepository.findAll().sortedBy { it.id }

    @Test
    fun `키가 없거나 틀리면 401 이고 저장하지 않는다`() {
        assertThat(post(sample, key = null).statusCode()).isEqualTo(401)
        assertThat(post(sample, key = "wrong").statusCode()).isEqualTo(401)
        assertThat(repository.count()).isZero()
    }

    @Test
    fun `알림 원문을 그대로 저장한다 (charset 이 없어도 UTF-8 한글)`() {
        val response = post(sample)

        assertThat(response.statusCode()).isEqualTo(200)
        assertThat(response.body()).contains("saved")
        val saved = repository.findAllByChatIdOrderByIdDesc(100L).single()
        assertThat(saved.body).isEqualTo(sample)
        assertThat(saved.sender).isEqualTo("com.shcard.smartpay")
        assertThat(saved.parseStatus).isEqualTo(LedgerParseStatus.PARSED)
    }

    @Test
    fun `받은 결제 알림은 바로 파싱해서 가맹점과 결제를 만든다`() {
        post(sample)

        val payment = transactions().single()
        assertThat(payment.amount).isEqualByComparingTo("12500")
        assertThat(payment.currency).isEqualTo("KRW")
        assertThat(payment.paymentMethod).isEqualTo("신한카드(1234)")
        assertThat(payment.rawMessageId).isEqualTo(repository.findAll().single().id)
        assertThat(merchantRepository.findAll().single().rawName).isEqualTo("스타벅스강남점")

        post(sample.replace("12,500원", "6,000원"))
        assertThat(merchantRepository.count()).isEqualTo(1)
        assertThat(transactions()).hasSize(2)
    }

    @Test
    fun `취소 알림은 원거래에 취소 시각을 찍고, 원거래가 없으면 음수로 넣는다`() {
        post(sample)
        post("[Web발신]\n신한카드(1234)승인취소 홍*동 12,500원 11/29 13:00 스타벅스강남점")

        val original = transactions().single()
        assertThat(original.canceledAt).isNotNull()

        post("[Web발신]\n신한카드(1234)승인취소 홍*동 3,000원 11/29 13:10 편의점")
        assertThat(transactions().last().amount).isEqualByComparingTo("-3000")
        assertThat(transactions().last().refund).isFalse()
    }

    private fun refundTemplate(category: String) = templateService.addTemplate(
        "K-패스 환급금",
        "{*}환급금 안내{*}K-패스 환급금 {amount}원{*}",
        "kind=REFUND\nmerchant=K-패스\ncategory=$category",
        true,
        refundNotice,
    )

    @Test
    fun `환급 알림은 원거래를 취소하지 않고, 받은 시각에 템플릿이 정한 분류의 음수로 넣는다`() {
        categoryService.add(100L, "교통/차량", "대중교통")
        val template = refundTemplate("교통/차량 > 대중교통")
        try {
            post(sample.replace("12,500원", "39,840원").replace("스타벅스강남점", "K-패스"))
            post(refundNotice, sourceApp = "com.kakao.talk")
            post(refundNotice, sourceApp = "com.samsung.android.messaging")

            val (payment, refund) = transactions()
            assertThat(payment.canceledAt).isNull()
            assertThat(refund.amount).isEqualByComparingTo("-39840")
            assertThat(refund.refund).isTrue()
            assertThat(refund.category?.label).isEqualTo("교통/차량 > 대중교통")
            val raw = repository.findAll().single { it.sender == "com.kakao.talk" }
            assertThat(refund.paidAt.toInstant()).isEqualTo(raw.receivedAt.toInstant())
            assertThat(questionRepository.findByTransactionId(refund.id)).isNull()
            assertThat(transactions()).hasSize(2)
        } finally {
            templateService.deleteTemplate(template.id)
        }
    }

    @Test
    fun `환급 템플릿의 분류가 목록에 없으면 미분류로 넣어 사람이 고르게 한다`() {
        val template = refundTemplate("없는 분류")
        try {
            post(refundNotice, sourceApp = "com.kakao.talk")

            assertThat(transactions().single()).extracting("refund", "category").containsExactly(true, null)
        } finally {
            templateService.deleteTemplate(template.id)
        }
    }

    @Test
    fun `결제가 아닌 알림은 IGNORED, 맞는 템플릿이 없는 결제 알림은 PENDING 으로 원문만 남긴다 (새 형식 확인 대기)`() {
        post("(광고)신한카드 결제하면 최대 10,000원 할인!")
        post("신한카드 승인 완료")

        val byStatus = repository.findAll().associate { it.parseStatus to it.parseError }
        assertThat(byStatus).containsEntry(LedgerParseStatus.IGNORED, "광고").containsEntry(LedgerParseStatus.PENDING, LedgerIngestService.AWAIT_TEMPLATE)
        assertThat(transactions()).isEmpty()
    }

    @Test
    fun `다시 처리하면 PENDING 원문도 결제가 되고, 이미 결제가 된 원문은 건드리지 않는다`() {
        post(sample)
        repository.save(
            LedgerRawMessage(100L, LedgerRawSource.NOTIFICATION, "test", "삼성카드(5678)승인 홍*동 9,900원 11/29 08:00 김밥천국", "h-1", ZonedDateTime.now()),
        )

        val result = ingestService.reprocess(100L)

        assertThat(result.processed).isEqualTo(1)
        assertThat(result.parsed).isEqualTo(1)
        assertThat(transactions().map { it.amount.toInt() }).containsExactly(12500, 9900)
    }

    @Test
    fun `같은 결제를 알리는 다른 알림(시각 · 금액 · 결제수단 · 가맹점이 같음)은 결제를 또 만들지 않는다`() {
        post("하나카드\n[Web발신]\n하나0*3*체크승인 김*현 21,000원11/29 17:13 쿠팡이츠", sourceApp = "com.samsung.android.messaging")
        post("하나카드\n[Web발신]\n하나0*3*체크승인 김*현 21,000원11/29 17:13 쿠팡이츠 ", sourceApp = "com.other.sms")
        post(
            "toy / feat/ledger-fx - Claude 완료됨\n배포가 끝났고 외화 환산이 동작합니다. | 결제 | 금액 | 원화 | 분류 | |---|---|---|---| " +
                "| 11-29 17:13 쿠팡이츠 · 하나카드(0*3*) | 21,000원 | 21,000원 | **식비 > 배달** (가마치 통닭) | …",
            sourceApp = "dev.orca.app",
        )
        post("하나카드\n[Web발신]\n하나0*3*체크승인 김*현 3,000원11/29 17:13 쿠팡이츠", sourceApp = "com.samsung.android.messaging")

        assertThat(transactions().map { it.amount.toInt() }).containsExactly(21000, 3000)
        val ignored = repository.findAll().single { it.sender == "com.other.sms" }
        assertThat(ignored.parseStatus).isEqualTo(LedgerParseStatus.IGNORED)
        assertThat(ignored.parseError).contains("같은 결제 알림이 이미 있음")
        assertThat(repository.findAll().single { it.sender == "dev.orca.app" }.parseStatus).isEqualTo(LedgerParseStatus.PENDING)
    }

    @Test
    fun `같은 카드 · 같은 분 · 같은 금액이라도 가맹점이 다르면 다른 결제다`() {
        post(shinhanApp("4,500", "메가커피 역삼점", "100,000"))
        post(shinhanApp("4,500", "김밥천국", "104,500"))

        assertThat(transactions().map { it.amount.toInt() }).containsExactly(4500, 4500)
        assertThat(repository.findAll().map { it.parseStatus }).containsOnly(LedgerParseStatus.PARSED)
    }

    @Test
    fun `같은 가맹점에 같은 분 · 같은 금액으로 두 번 결제해도 누적금액이 다르면 다른 결제다`() {
        post(shinhanApp("4,500", "메가커피 역삼점", "100,000"))
        post(shinhanApp("4,500", "메가커피 역삼점", "104,500"))
        post("[Web발신]\n신한카드(1234)승인 홍*동 4,500원(일시불)11/29 12:00 메가커피 역삼점 누적104,500원", sourceApp = "com.samsung.android.messaging")

        assertThat(transactions().map { it.amount.toInt() }).containsExactly(4500, 4500)
        assertThat(repository.findAll().single { it.sender == "com.samsung.android.messaging" }.parseError).contains("같은 결제 알림이 이미 있음")
    }

    private fun shinhanApp(amount: String, merchant: String, cumulative: String) = "[신한카드]\n[신한카드(1234)승인] 홍*동\n- 승인금액: ${amount}원(일시불)\n- 승인일시: 11/29 12:00\n- 가맹점명: $merchant\n- 누적금액: ${cumulative}원\n\n[신한카드 1544-7000]"

    @Test
    fun `삼성페이 알림과 카드 문자가 같은 결제를 알리면 하나만 남기고, 결제수단은 문자에서 채운다`() {
        val now = ZonedDateTime.now(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MM/dd HH:mm"))
        fun sms(amount: String) = "하나카드\n[Web발신]\n하나0*3*체크승인 김*현 ${amount}원$now 순김밥"

        post("₩4,000 결제 완료\n순김밥", sourceApp = "com.samsung.android.spay")
        post(sms("4,000"), sourceApp = "com.samsung.android.messaging")
        assertThat(transactions().map { it.amount.toInt() to it.paymentMethod }).containsExactly(4000 to "하나카드(0*3*)")
        assertThat(repository.findAll().single { it.sender == "com.samsung.android.messaging" }.parseError).contains("다른 앱이 알린 같은 결제", "결제수단을 채움")

        clean()
        post(sms("4,000"), sourceApp = "com.samsung.android.messaging")
        post("₩4,000 결제 완료\n순 김밥", sourceApp = "com.samsung.android.spay")
        post("₩4,500 결제 완료\n순김밥", sourceApp = "com.samsung.android.spay")
        assertThat(transactions().map { it.amount.toInt() }).containsExactly(4000, 4500)
    }

    @Test
    fun `출금 알림은 정한 상대만 묻지 않고 정한 이름 · 분류로 결제가 되고, 나머지 출금은 원문만 남는다`() {
        val now = ZonedDateTime.now(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MM.dd HH:mm"))
        fun withdrawal(amount: String, to: String) = "출금\n${amount}원 $to 입출금(1234)\r\n$now"
        val bank = "com.shinhan.sbanking"

        post(withdrawal("400,000", "홍길동"), sourceApp = bank)
        assertThat(transactions()).isEmpty()
        assertThat(repository.findAll().single().parseError).contains("결제로 넣는 상대가 아님: 홍길동")

        categoryService.add(100L, "주거/통신", "월세")
        withdrawalService.add(100L, "홍길동", "월세", "주거/통신 > 월세")
        assertThat(ingestService.reprocess(100L).parsed).isEqualTo(1)
        post(withdrawal("30,000", "김철수"), sourceApp = bank)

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

    @Test
    fun `같은 앱의 같은 알림은 한 번만 저장한다`() {
        post(sample)

        assertThat(post(sample).body()).contains("duplicate")
        assertThat(post(sample, sourceApp = "kakao").body()).contains("saved")
        assertThat(repository.count()).isEqualTo(2)
    }

    @Test
    fun `날짜 없는 같은 글자의 알림이 다른 날 다시 오면 새 원문으로 저장하고 결제도 따로 만든다`() {
        val spay = "com.samsung.android.spay"
        val body = "₩4,000 결제 완료\n순김밥"
        val weekAgo = ZonedDateTime.now(ZoneId.of("Asia/Seoul")).minusDays(7).withSecond(0).withNano(0)
        ingestService.addRawMessage(100L, spay, body, weekAgo.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")))

        val response = post(body, sourceApp = spay)

        assertThat(response.body()).contains("saved")
        assertThat(repository.findAll().map { it.parseStatus }).containsExactly(LedgerParseStatus.PARSED, LedgerParseStatus.PARSED)
        val (old, new) = transactions()
        assertThat(old.paidAt.toInstant()).isEqualTo(weekAgo.toInstant())
        assertThat(new.paidAt.toLocalDate()).isAfter(old.paidAt.toLocalDate())
        assertThat(listOf(old, new).map { it.amount.toInt() }).containsExactly(4000, 4000)
    }

    @Test
    fun `손으로 넣는 원문도 받은 시각이 가까운 같은 알림만 중복으로 보고, 다른 날이면 저장한다`() {
        val spay = "com.samsung.android.spay"
        val body = "₩4,000 결제 완료\n순김밥"
        val at = ZonedDateTime.now(ZoneId.of("Asia/Seoul")).minusDays(3)
        fun add(time: ZonedDateTime) = ingestService.addRawMessage(100L, spay, body, time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")))

        add(at)
        assertThatThrownBy { add(at.plusMinutes(1)) }.isInstanceOf(InvalidNotificationException::class.java)
        add(at.plusDays(1))

        assertThat(repository.count()).isEqualTo(2)
        assertThat(transactions()).hasSize(2)
    }

    @Test
    fun `같은 10분 칸에 같은 알림이 동시에 들어오면 DB 가 하나만 받는다`() {
        val at = ZonedDateTime.now(ZoneId.systemDefault()).withMinute(0).withSecond(1)
        fun raw(time: ZonedDateTime) = LedgerRawMessage(100L, LedgerRawSource.NOTIFICATION, "app", "같은 알림", "same-hash", time)
        repository.save(raw(at))

        assertThatThrownBy { repository.save(raw(at.plusMinutes(9))) }.isInstanceOf(DataIntegrityViolationException::class.java)
        repository.save(raw(at.plusMinutes(10)))
        assertThat(repository.count()).isEqualTo(2)
    }

    @Test
    fun `빈 본문은 저장하지 않고, 너무 긴 본문은 413`() {
        assertThat(post("   ").body()).contains("empty")
        assertThat(post("가".repeat(4001)).statusCode()).isEqualTo(413)
        assertThat(repository.count()).isZero()
    }

    @Test
    fun `길이는 저장할 때와 같은 기준(보이지 않는 글자 · 앞뒤 공백 뺀 글자 수)으로 잰다`() {
        assertThat(post("가".repeat(4000) + "​".repeat(10) + "  ").body()).contains("saved")
        assertThat(repository.findAll().single().body).hasSize(4000)
        assertThatThrownBy { ingestService.ingestNotification(100L, "app", "나".repeat(4001)) }
            .isInstanceOf(InvalidNotificationException::class.java)
            .hasMessage("알림이 4000자를 넘는다옹")
    }

    @Test
    fun `hook 은 로그인 페이지로 보내지 않고, 다른 페이지는 여전히 로그인이 필요하다`() {
        val page = client.send(HttpRequest.newBuilder(URI("http://localhost:$port/")).GET().build(), HttpResponse.BodyHandlers.ofString())

        assertThat(post(sample).statusCode()).isEqualTo(200)
        assertThat(page.statusCode()).isEqualTo(302)
    }

    @Test
    fun `IP 하나당 1분에 정한 수까지만 받는다`() {
        var now = Instant.parse("2026-11-29T12:00:10Z")
        val clock = object : Clock() {
            override fun getZone() = ZoneOffset.UTC
            override fun withZone(zone: java.time.ZoneId?) = this
            override fun instant() = now
        }
        val limiter = HookRateLimiter(2, clock)

        assertThat((1..3).map { limiter.tryAcquire("1.2.3.4") }).containsExactly(true, true, false)
        assertThat(limiter.tryAcquire("5.6.7.8")).isTrue()

        now = now.plusSeconds(60)
        assertThat(limiter.tryAcquire("1.2.3.4")).isTrue()
    }
}
