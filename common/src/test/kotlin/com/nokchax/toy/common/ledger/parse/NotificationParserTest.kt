package com.nokchax.toy.common.ledger.parse

import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterType
import com.nokchax.toy.common.ledger.parse.NotificationFixture.RECEIVED_AT
import com.nokchax.toy.common.ledger.parse.NotificationFixture.SEEDED_FILTERS
import com.nokchax.toy.common.ledger.parse.NotificationFixture.SEEDED_TEMPLATES
import com.nokchax.toy.common.ledger.parse.NotificationFixture.at
import com.nokchax.toy.common.ledger.parse.NotificationFixture.payment
import com.nokchax.toy.common.ledger.parse.NotificationFixture.rule
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.ZonedDateTime

class NotificationParserTest {
    private fun parse(body: String, at: ZonedDateTime = RECEIVED_AT, sender: String? = "app") = NotificationParser.parse(body, at, sender, SEEDED_FILTERS, SEEDED_TEMPLATES)

    private fun read(rule: TemplateRule, body: String) = NotificationParser.parse(body, RECEIVED_AT, "app", emptyList(), listOf(rule))

    @Test
    fun `마이그레이션의 템플릿은 모두 올바르다`() {
        assertThat(SEEDED_TEMPLATES).hasSize(11)
        assertThat(SEEDED_TEMPLATES.filter { it.template.variable("cumulative") != null }.map { it.name }).containsExactly("신한카드 해외승인 문자", "신한카드 앱 승인", "신한카드 승인 문자 (누적)")
        assertThat(SEEDED_FILTERS.single().values).contains("com.Slack", "org.telegram.messenger")
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("seededFormats")
    fun `마이그레이션의 템플릿으로 지금까지 받은 알림 형식을 읽는다`(case: String, body: String, at: ZonedDateTime, expected: ParseResult.Payment) {
        assertThat(parse(body, at)).usingRecursiveComparison().ignoringFields("templateId").isEqualTo(expected)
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
    fun `거르는 앱(메신저)의 알림은 결제가 아니고, 결제 같지 않은 알림은 새 형식으로 묻지 않는다`() {
        val notice = "공지 채널: 자금팀\n11월 법인카드 및 회계 마감 안내. 미승인 건은 지급이월 될 수 있습니다. 1. 마감완료기한 : 2026년 12월 3일(목)"

        assertThat(parse(notice, sender = "com.Slack")).isEqualTo(ParseResult.NotPayment("거르는 앱의 알림 (com.Slack)"))
        assertThat(parse(notice, sender = "com.samsung.android.messaging")).isEqualTo(ParseResult.NoTemplate)
    }

    @Test
    fun `보낸 앱 필터는 모두 통과해야 템플릿을 맞춰 본다`() {
        val filters = listOf(NotificationFilter(LedgerNotificationFilterType.SENDER, listOf("com.samsung.android.spay")))
        val both = filters + NotificationFilter(LedgerNotificationFilterType.SENDER_EXCLUDE, listOf("com.samsung.android.spay"))
        val body = "₩4,000 결제 완료\n순김밥"

        assertThat(NotificationParser.parse(body, RECEIVED_AT, "com.samsung.android.spay", filters, SEEDED_TEMPLATES)).isInstanceOf(ParseResult.Payment::class.java)
        assertThat(NotificationParser.parse(body, RECEIVED_AT, "com.other", filters, SEEDED_TEMPLATES)).isEqualTo(ParseResult.NotPayment("받는 앱이 아님 (com.other)"))
        assertThat(NotificationParser.parse(body, RECEIVED_AT, null, filters, SEEDED_TEMPLATES)).isInstanceOf(ParseResult.Payment::class.java)
        assertThat(NotificationParser.parse(body, RECEIVED_AT, "com.samsung.android.spay", both, SEEDED_TEMPLATES)).isInstanceOf(ParseResult.NotPayment::class.java)
    }

    @Test
    fun `field_mappings 는 고정값과 변수 조합을 쓴다`() {
        val p = read(rule("{*}하나{card}체크승인 {*} {amount}원{*}{datetime} {merchant}", "paymentMethod=하나카드({card})\nkind=CANCEL"), "하나1*2*체크승인 홍*동 4,000원12/02 18:02 순김밥")
            as ParseResult.Payment

        assertThat(p.paymentMethod).isEqualTo("하나카드(1*2*)")
        assertThat(p.kind).isEqualTo(PaymentKind.CANCEL)
        assertThat(p.paidAt).isEqualTo(RECEIVED_AT.withMonth(12).withDayOfMonth(2).withHour(18).withMinute(2).withSecond(0).minusYears(1))
        assertThat(p.templateId).isEqualTo(1)
    }

    @ParameterizedTest(name = "{0} → {3}")
    @MethodSource("currencies")
    fun `통화는 금액 힌트 · {currency} · 고정값 순서로 정하고, 없으면 원화`(pattern: String, mappings: String?, body: String, currency: String) {
        assertThat((read(rule(pattern, mappings), body) as ParseResult.Payment).currency).isEqualTo(currency)
    }

    @ParameterizedTest(name = "{1} → {2}")
    @MethodSource("installments")
    fun `할부는 {installments}, 없으면 원문의 N개월, 그것도 없으면 일시불`(pattern: String, body: String, months: Int) {
        assertThat((read(rule(pattern), body) as ParseResult.Payment).installmentMonths).isEqualTo(months)
    }

    @Test
    fun `{cumulative} 는 숫자를 읽고, 숫자가 없으면 비워 둔다`() {
        val rule = rule("{amount}원 {merchant} 누적{cumulative}")
        assertThat((read(rule, "9,000원 김밥천국 누적 1,234원") as ParseResult.Payment).cumulative).isEqualByComparingTo("1234")
        assertThat((read(rule, "9,000원 김밥천국 누적 -") as ParseResult.Payment).cumulative).isNull()
    }

    @Test
    fun `결제가 아닌 템플릿에 맞으면 NotPayment`() {
        assertThat(read(rule("{*}전자결재{*}", isPayment = false), "카카오그룹 전자결재시스템\n요청한 결재 문서가 승인완료 되었습니다."))
            .isEqualTo(ParseResult.NotPayment("결제가 아닌 형식 (템플릿 #1 테스트)"))
    }

    companion object {
        @JvmStatic
        fun seededFormats(): List<Arguments> = listOf(
            arguments("토스 앱 (카드 ・ 가맹점(일시불), 아래 안내 문구는 가맹점이 아님)", "66,400원 결제 완료\nMr.Life ・ 무신사(일시불)\n보너스 포인트 적립 가능", RECEIVED_AT, payment("66400", "무신사", "Mr.Life")),
            arguments("토스 앱 할부", "120,000원 결제 완료\n삼성카드 ・ 오늘의집(3개월)\n이벤트 혜택 확인하기", RECEIVED_AT, payment("120000", "오늘의집", "삼성카드", installmentMonths = 3)),
            arguments(
                "신한 한 줄 문자",
                "[Web발신]\n신한카드(1234)승인 홍*동 12,500원(일시불)11/29 12:34 스타벅스강남점 누적1,234,567원",
                RECEIVED_AT,
                payment("12500", "스타벅스강남점", "신한카드(1234)", at(11, 29, 12, 34), cumulative = "1234567"),
            ),
            arguments("KB 여러 줄 문자도 순서가 같으면 신한 문자 템플릿", "[Web발신]\nKB국민카드1*2*승인\n홍*동님\n8,000원 일시불\n11/29 12:34\nGS25역삼점\n누적 345,000원", RECEIVED_AT, payment("8000", "GS25역삼점", "KB국민카드1*2*", at(11, 29, 12, 34), cumulative = "345000")),
            arguments("신한 문자 할부는 원문의 N개월", "신한카드(1234)승인 홍*동 1,250,000원(03개월)11/28 21:05 쿠팡 주식회사", RECEIVED_AT, payment("1250000", "쿠팡 주식회사", "신한카드(1234)", at(11, 28, 21, 5), installmentMonths = 3)),
            arguments(
                "신한 카드사 앱 (항목 이름이 붙은 줄)",
                "[신한카드]\n[신한카드(1234)승인] 홍*동\n- 승인금액: 81,580원(일시불)\n- 승인일시: 11/29 20:27\n- 가맹점명: 네이버페이\n- 누적금액: 660,625원\n\n[신한카드 1544-7000]",
                RECEIVED_AT,
                payment("81580", "네이버페이", "신한카드(1234)", at(11, 29, 20, 27), cumulative = "660625"),
            ),
            arguments("누적금액 줄은 가맹점이 아니다", "신한카드(1234)승인 홍*동 9,000원 11/29 12:00 김밥천국\n누적금액: 660,625원", RECEIVED_AT, payment("9000", "김밥천국", "신한카드(1234)", at(11, 29, 12, 0), cumulative = "660625")),
            arguments(
                "신한 해외 결제 (달러)",
                "⁨신한카드 승인안내⁩\n[Web발신]\n신한(1234)해외승인 홍*동 5.50 달러        (US)11/29 17:36 ANTHROPIC 누적579,045원",
                RECEIVED_AT,
                payment("5.50", "ANTHROPIC", "신한카드(1234)", at(11, 29, 17, 36), currency = "USD", cumulative = "579045"),
            ),
            arguments("승인 취소", "신한카드(1234)승인취소 홍*동 12,500원 11/29 13:00 스타벅스강남점", RECEIVED_AT, payment("12500", "스타벅스강남점", "신한카드(1234)", at(11, 29, 13, 0), kind = PaymentKind.CANCEL)),
            arguments("승인 취소 (누적 금액)", "신한카드(1234)승인취소 홍*동 12,500원 11/29 13:00 스타벅스강남점 누적1,000원", RECEIVED_AT, payment("12500", "스타벅스강남점", "신한카드(1234)", at(11, 29, 13, 0), kind = PaymentKind.CANCEL)),
            // 문자 앱이 연락처 이름 앞뒤에 보이지 않는 방향 제어 문자(U+2068, U+2069)를 붙인다
            arguments("하나 체크카드 문자 (첫 줄은 보이지 않는 글자로 감싼 연락처 이름)", "⁨하나카드⁩\n[Web발신]\n하나1*2*체크승인 홍*동 21,000원11/29 17:13 쿠팡이츠", RECEIVED_AT, payment("21000", "쿠팡이츠", "하나카드(1*2*)", at(11, 29, 17, 13))),
            arguments("하나 체크카드 문자 (연락처에 없는 번호)", "[Web발신]\n하나1*2*체크승인 홍*동 21,000원11/29 17:13 쿠팡이츠", RECEIVED_AT, payment("21000", "쿠팡이츠", "하나카드(1*2*)", at(11, 29, 17, 13))),
            arguments("삼성페이 (결제수단 없음, 시각은 받은 시각)", "₩4,000 결제 완료\n순김밥", RECEIVED_AT, payment("4000", "순김밥", null)),
            arguments(
                "텔레그램으로 보낸 테스트 알림 (제목 줄 + 본문, 결제수단에는 [테스트] 를 붙이지 않는다)",
                "괭봇\n[테스트]신한카드(1234)승인 홍*동 12,500원(일시불)11/29 16:40 스타벅스강남점 누적1,234,567원",
                RECEIVED_AT,
                payment("12500", "스타벅스강남점", "신한카드(1234)", at(11, 29, 16, 40), cumulative = "1234567"),
            ),
            arguments("12월 31일 결제를 1월 1일에 받으면 작년", "신한카드(1234)승인 홍*동 9,000원 12/31 23:50 편의점", at(1, 1, 0, 5, year = 2027), payment("9000", "편의점", "신한카드(1234)", at(12, 31, 23, 50))),
            arguments("은행 출금 (사람에게)", "출금\n400,000원 홍길동 입출금(1234)\r\n11.29 11:21", RECEIVED_AT, payment("400000", "홍길동", "입출금(1234)", at(11, 29, 11, 21), withdrawal = true)),
            arguments("은행 출금 (계좌로)", "출금\n1,090,980원 110123456789 입출금(1234)\n11.29 06:00", RECEIVED_AT, payment("1090980", "110123456789", "입출금(1234)", at(11, 29, 6, 0), withdrawal = true)),
            arguments("은행 출금 (텔레그램 명령으로 넣어 줄바꿈이 공백)", "출금 50,000원 110123456789 입출금(1234) 12.03 06:00", RECEIVED_AT, payment("50000", "110123456789", "입출금(1234)", at(12, 3, 6, 0, year = 2025), withdrawal = true)),
            arguments("카드 결제는 출금이 아니다", "하나카드\n[Web발신]\n하나1*2*체크승인 홍*동 4,000원11/29 12:34 순김밥", RECEIVED_AT, payment("4000", "순김밥", "하나카드(1*2*)", at(11, 29, 12, 34))),
        )

        @JvmStatic
        fun currencies(): List<Arguments> = listOf(
            arguments("{amount:usd} 결제 {merchant}", null, "12.99 결제 NETFLIX", "USD"),
            arguments("{currency} {amount} 결제 {merchant}", null, "JPY 1,200 결제 로손", "JPY"),
            arguments("{amount} {currency} 결제 {merchant}", null, "5.50 달러 결제 ANTHROPIC", "USD"),
            arguments("{amount} 결제 {merchant}", "currency=EUR", "9.99 결제 SPOTIFY", "EUR"),
            arguments("{amount}원 결제 {merchant}", null, "9,000원 결제 김밥천국", "KRW"),
        )

        @JvmStatic
        fun installments(): List<Arguments> = listOf(
            arguments("{amount}원({installments}) {merchant}", "120,000원(3개월) 오늘의집", 3),
            arguments("{amount}원{*} {merchant}", "1,250,000원 03개월 쿠팡", 3),
            arguments("{amount}원 결제 {merchant}", "9,000원 결제 김밥천국", 0),
        )
    }
}
