package com.nokchax.toy.common.ledger

import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.math.BigDecimal
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 마이그레이션(V20)으로 넣은 템플릿 · 필터로 지금까지 받은 알림 형식을 읽는다 (DB 없이 SQL 의 값을 그대로 읽어 쓴다).
 * 예시의 이름 · 카드번호는 가짜다. 새 형식은 템플릿을 추가하고(봇 승인 · MCP) 여기에 예시를 추가한다.
 */
class NotificationParserTest {
    private val seoul = ZoneId.of("Asia/Seoul")
    private val receivedAt = ZonedDateTime.of(2026, 11, 29, 12, 35, 0, 0, seoul)

    private fun parse(body: String, at: ZonedDateTime = receivedAt, sender: String? = "app") = NotificationParser.parse(body, at, sender, SEEDED_FILTERS, SEEDED_TEMPLATES)

    private fun payment(body: String, at: ZonedDateTime = receivedAt) = parse(body, at) as ParseResult.Payment

    private fun at(month: Int, day: Int, hour: Int, minute: Int, year: Int = 2026) = ZonedDateTime.of(year, month, day, hour, minute, 0, 0, seoul)

    @Test
    fun `마이그레이션의 템플릿은 모두 올바르다`() {
        assertThat(SEEDED_TEMPLATES).hasSize(11)
        assertThat(SEEDED_FILTERS.single().values).contains("com.Slack", "org.telegram.messenger")
    }

    @Test
    fun `토스 앱 알림 (카드 ・ 가맹점(일시불) 줄, 아래 안내 문구는 가맹점이 아님)`() {
        val p = payment("66,400원 결제 완료\nMr.Life ・ 무신사(일시불)\n보너스 포인트 적립 가능")

        assertThat(p.merchant).isEqualTo("무신사")
        assertThat(p.paymentMethod).isEqualTo("Mr.Life")
        assertThat(p.amount).isEqualByComparingTo("66400")
        assertThat(p.installmentMonths).isZero()
        assertThat(p.paidAt).isEqualTo(receivedAt)

        val installment = payment("120,000원 결제 완료\n삼성카드 ・ 오늘의집(3개월)\n이벤트 혜택 확인하기")
        assertThat(installment.merchant).isEqualTo("오늘의집")
        assertThat(installment.installmentMonths).isEqualTo(3)
    }

    @Test
    fun `거르는 앱(메신저)의 알림은 결제가 아니고, 결제 같지 않은 알림은 새 형식으로 묻지 않는다`() {
        val notice = "공지 채널: 자금팀\n11월 법인카드 및 회계 마감 안내. 미승인 건은 지급이월 될 수 있습니다. 1. 마감완료기한 : 2026년 12월 3일(목)"

        assertThat(parse(notice, sender = "com.Slack")).isEqualTo(ParseResult.NotPayment("거르는 앱의 알림 (com.Slack)"))
        // 메신저가 아니면 템플릿을 맞춰 보고, 맞는 게 없지만 "승인" 이 있어 새 형식으로 본다
        assertThat(parse(notice, sender = "com.samsung.android.messaging")).isEqualTo(ParseResult.NoTemplate)
    }

    @Test
    fun `한 줄 문자 (신한 형식)`() {
        val p = payment("[Web발신]\n신한카드(1234)승인 홍*동 12,500원(일시불)11/29 12:34 스타벅스강남점 누적1,234,567원")

        assertThat(p.kind).isEqualTo(PaymentKind.APPROVAL)
        assertThat(p.amount).isEqualByComparingTo("12500")
        assertThat(p.currency).isEqualTo("KRW")
        assertThat(p.paidAt).isEqualTo(at(11, 29, 12, 34))
        assertThat(p.merchant).isEqualTo("스타벅스강남점")
        assertThat(p.paymentMethod).isEqualTo("신한카드(1234)")
        assertThat(p.installmentMonths).isZero()
    }

    @Test
    fun `줄이 나뉜 문자도 순서가 같으면 신한 문자 템플릿으로 읽는다 (KB 여러 줄)`() {
        val p = payment("[Web발신]\nKB국민카드1*2*승인\n홍*동님\n8,000원 일시불\n11/29 12:34\nGS25역삼점\n누적 345,000원")

        assertThat(p.amount).isEqualByComparingTo("8000")
        assertThat(p.merchant).isEqualTo("GS25역삼점")
        assertThat(p.paidAt).isEqualTo(at(11, 29, 12, 34))
    }

    @Test
    fun `신한 문자 할부는 원문의 N개월`() {
        val p = payment("신한카드(1234)승인 홍*동 1,250,000원(03개월)11/28 21:05 쿠팡 주식회사")

        assertThat(p.installmentMonths).isEqualTo(3)
        assertThat(p.merchant).isEqualTo("쿠팡 주식회사")
    }

    @Test
    fun `카드사 앱 알림 (항목 이름이 붙은 줄, 신한 앱 형식)`() {
        val p = payment(
            "[신한카드]\n[신한카드(1234)승인] 홍*동\n- 승인금액: 81,580원(일시불)\n- 승인일시: 11/29 20:27\n- 가맹점명: 네이버페이\n- 누적금액: 660,625원\n\n[신한카드 1544-7000]",
        )

        assertThat(p.amount).isEqualByComparingTo("81580")
        assertThat(p.merchant).isEqualTo("네이버페이")
        assertThat(p.paymentMethod).isEqualTo("신한카드(1234)")
        assertThat(p.paidAt).isEqualTo(at(11, 29, 20, 27))
        assertThat(p.installmentMonths).isZero()
    }

    @Test
    fun `누적금액 줄은 가맹점이 아니다`() {
        assertThat(payment("신한카드(1234)승인 홍*동 9,000원 11/29 12:00 김밥천국\n누적금액: 660,625원").merchant).isEqualTo("김밥천국")
    }

    @Test
    fun `해외 결제 (신한 문자, 달러)`() {
        val p = payment("⁨신한카드 승인안내⁩\n[Web발신]\n신한(1234)해외승인 홍*동 5.50 달러        (US)11/29 17:36 ANTHROPIC 누적579,045원")

        assertThat(p.currency).isEqualTo("USD")
        assertThat(p.amount).isEqualByComparingTo("5.50")
        assertThat(p.merchant).isEqualTo("ANTHROPIC")
        assertThat(p.paymentMethod).isEqualTo("신한카드(1234)")
        assertThat(p.paidAt).isEqualTo(at(11, 29, 17, 36))
    }

    @Test
    fun `승인 취소`() {
        val p = payment("신한카드(1234)승인취소 홍*동 12,500원 11/29 13:00 스타벅스강남점")

        assertThat(p.kind).isEqualTo(PaymentKind.CANCEL)
        assertThat(p.amount).isEqualByComparingTo("12500")
        assertThat(p.merchant).isEqualTo("스타벅스강남점")
        assertThat(payment("신한카드(1234)승인취소 홍*동 12,500원 11/29 13:00 스타벅스강남점 누적1,000원").merchant).isEqualTo("스타벅스강남점")
    }

    @Test
    fun `하나 체크카드 문자 (삼성 문자 앱, 첫 줄은 연락처 이름)`() {
        // 문자 앱이 연락처 이름 앞뒤에 보이지 않는 방향 제어 문자(U+2068, U+2069)를 붙인다
        val p = payment("⁨하나카드⁩\n[Web발신]\n하나1*2*체크승인 홍*동 21,000원11/29 17:13 쿠팡이츠")

        assertThat(p.amount).isEqualByComparingTo("21000")
        assertThat(p.paidAt).isEqualTo(at(11, 29, 17, 13))
        assertThat(p.merchant).isEqualTo("쿠팡이츠")
        assertThat(p.paymentMethod).isEqualTo("하나카드(1*2*)")
        // 연락처에 없는 번호라 첫 줄이 없어도 같다
        assertThat(payment("[Web발신]\n하나1*2*체크승인 홍*동 21,000원11/29 17:13 쿠팡이츠").paymentMethod).isEqualTo("하나카드(1*2*)")
    }

    @Test
    fun `삼성페이 결제 완료 (결제수단 없음, 시각은 받은 시각)`() {
        val p = payment("₩4,000 결제 완료\n순김밥")

        assertThat(p.amount).isEqualByComparingTo("4000")
        assertThat(p.merchant).isEqualTo("순김밥")
        assertThat(p.paymentMethod).isNull()
        assertThat(p.paidAt).isEqualTo(receivedAt)
    }

    @Test
    fun `텔레그램으로 보낸 테스트 알림 (제목 줄 + 본문)`() {
        val p = payment("괭봇\n[테스트]신한카드(1234)승인 홍*동 12,500원(일시불)11/29 16:40 스타벅스강남점 누적1,234,567원")

        assertThat(p.amount).isEqualByComparingTo("12500")
        assertThat(p.merchant).isEqualTo("스타벅스강남점")
    }

    @Test
    fun `12월 31일 결제를 1월 1일에 받으면 작년`() {
        val p = payment("신한카드(1234)승인 홍*동 9,000원 12/31 23:50 편의점", at(1, 1, 0, 5, year = 2027))

        assertThat(p.paidAt).isEqualTo(at(12, 31, 23, 50, year = 2026))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "(광고)신한카드 결제하면 최대 10,000원 할인!",
            "[신한카드] 이번 달 결제 예정 금액 523,400원 (결제일 12/14)",
            "신한카드(1234) 승인거절 홍*동 12,500원 한도초과",
            "삼성카드 결제 비밀번호 3회 오류",
            "택배가 도착했습니다",
            "입금\n2,000,000원 주식회사가나 입출금(1234)\n11.29 09:00",
            "카카오그룹 전자결재시스템\n요청한 결재 문서가 승인완료 되었습니다.\n\n[개인법인카드 정산서]",
        ],
    )
    fun `결제가 아닌 알림`(body: String) {
        assertThat(parse(body)).isInstanceOf(ParseResult.NotPayment::class.java)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "현대카드 승인 1,250,000 일시불 11/29 10:00 이마트 성수점",
            "카카오페이\n결제 완료\n4,500원 · 메가커피 역삼점",
            "신한카드 승인 완료",
        ],
    )
    fun `맞는 템플릿이 없는 결제 알림은 새 형식 (Claude 초안 → 사람 확인)`(body: String) {
        assertThat(parse(body)).isEqualTo(ParseResult.NoTemplate)
    }

    @Test
    fun `은행 출금 알림은 받는 쪽을 가맹점, 출금 계좌를 결제수단으로 읽는다`() {
        val toPerson = payment("출금\n400,000원 홍길동 입출금(1234)\r\n11.29 11:21")
        assertThat(toPerson.withdrawal).isTrue()
        assertThat(toPerson.merchant).isEqualTo("홍길동")
        assertThat(toPerson.paymentMethod).isEqualTo("입출금(1234)")
        assertThat(toPerson.amount).isEqualByComparingTo("400000")
        assertThat(toPerson.paidAt).isEqualTo(at(11, 29, 11, 21))

        val toAccount = payment("출금\n1,090,980원 110123456789 입출금(1234)\n11.29 06:00")
        assertThat(toAccount.merchant).isEqualTo("110123456789")
        assertThat(toAccount.amount).isEqualByComparingTo(BigDecimal("1090980"))

        // 텔레그램 명령으로 넣으면 줄바꿈이 공백이 된다
        assertThat(payment("출금 50,000원 110123456789 입출금(1234) 12.03 06:00").merchant).isEqualTo("110123456789")
        // 카드 결제는 출금이 아니다
        assertThat(payment("하나카드\n[Web발신]\n하나1*2*체크승인 홍*동 4,000원11/29 12:34 순김밥").withdrawal).isFalse()
    }

    @Test
    fun `보낸 앱 필터 - 목록에 있는 앱만 통과하고, 보낸 앱이 없는(직접 넣은) 알림은 통과한다`() {
        val filters = listOf(NotificationFilter(LedgerNotificationFilterType.SENDER, listOf("com.samsung.android.spay")))
        val body = "₩4,000 결제 완료\n순김밥"

        assertThat(NotificationParser.parse(body, receivedAt, "com.samsung.android.spay", filters, SEEDED_TEMPLATES)).isInstanceOf(ParseResult.Payment::class.java)
        assertThat(NotificationParser.parse(body, receivedAt, "com.other", filters, SEEDED_TEMPLATES)).isEqualTo(ParseResult.NotPayment("받는 앱이 아님 (com.other)"))
        assertThat(NotificationParser.parse(body, receivedAt, null, filters, SEEDED_TEMPLATES)).isInstanceOf(ParseResult.Payment::class.java)
        // 모든 필터를 통과해야 한다 (AND)
        val both = filters + NotificationFilter(LedgerNotificationFilterType.SENDER_EXCLUDE, listOf("com.samsung.android.spay"))
        assertThat(NotificationParser.parse(body, receivedAt, "com.samsung.android.spay", both, SEEDED_TEMPLATES)).isInstanceOf(ParseResult.NotPayment::class.java)
    }

    companion object {
        private val MIGRATION = NotificationParserTest::class.java.getResource("/db/migration/V20__ledger_notification_templates.sql")!!.readText()

        /** insert 의 (name, pattern, field_mappings, is_payment, ...) */
        private val TEMPLATE_ROW = Regex("""\('([^']*)', '([^']*)', (null|'[^']*'), '(TRUE|FALSE)'""")

        val SEEDED_TEMPLATES: List<TemplateRule> = TEMPLATE_ROW.findAll(MIGRATION.substringAfter("insert into ledger_notification_templates")).mapIndexed { i, m ->
            val (name, pattern, mappings, isPayment) = m.destructured
            TemplateRule.of(i + 1L, name, pattern, mappings.takeIf { it != "null" }?.trim('\'')?.replace(", ", "\n"), isPayment == "TRUE")
        }.toList()

        val SEEDED_FILTERS: List<NotificationFilter> = listOf(
            NotificationFilter(
                LedgerNotificationFilterType.SENDER_EXCLUDE,
                Regex("""'([^']+)'""").findAll(MIGRATION.substringAfter("insert into ledger_notification_filters").substringAfter("char(10),").substringBefore("), now(6)")).map { it.groupValues[1] }.toList(),
            ),
        )
    }
}
