package com.nokchax.toy.common.ledger

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.math.BigDecimal
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 카드사 알림 형식을 흉내 낸 예시로 확인한다 (실제 원문이 아님. 이름 · 카드번호는 가짜).
 * 실제 원문이 쌓이면 형식별 예시를 여기에 추가한다.
 */
class NotificationParserTest {
    private val seoul = ZoneId.of("Asia/Seoul")
    private val receivedAt = ZonedDateTime.of(2026, 11, 29, 12, 35, 0, 0, seoul)

    private fun payment(body: String, at: ZonedDateTime = receivedAt) = NotificationParser.parse(body, at) as ParseResult.Payment

    private fun at(month: Int, day: Int, hour: Int, minute: Int, year: Int = 2026) = ZonedDateTime.of(year, month, day, hour, minute, 0, 0, seoul)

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
    fun `메신저 앱 알림은 결제가 아니고, 연도는 금액이 아니다`() {
        val notice = "공지 채널: 자금팀\n11월 법인카드 및 회계 마감 안내. 미승인 건은 지급이월 될 수 있습니다. 1. 마감완료기한 : 2026년 12월 3일(목) 2. 마감대상 (1) 법인카드 정산서"

        assertThat(NotificationParser.parse(notice, receivedAt, "com.Slack")).isEqualTo(ParseResult.NotPayment("메신저 앱 알림 (com.Slack)"))
        assertThat(NotificationParser.parse(notice, receivedAt, "com.samsung.android.messaging")).isEqualTo(ParseResult.Failure("금액을 찾지 못함"))
        assertThat(payment("신한카드(1234)승인 홍*동 12,500원 11/29 12:34 스타벅스강남점", receivedAt).amount).isEqualByComparingTo("12500")
    }

    @Test
    fun `전자결재 알림은 어느 앱에서 오든 결제가 아니다`() {
        val approval = "카카오그룹 전자결재시스템\n요청한 결재 문서가 승인완료 되었습니다.\n[개인법인카드 정산서]\n20,261,130원"
        val expected = ParseResult.NotPayment("전자결재 알림")

        assertThat(NotificationParser.parse(approval, receivedAt, "com.kakao.talk")).isEqualTo(expected)
        assertThat(NotificationParser.parse(approval, receivedAt)).isEqualTo(expected)
        assertThat(NotificationParser.parse("결재 문서가 승인되었습니다. 법인카드 사용 12,500원", receivedAt, "com.kakao.talk")).isEqualTo(expected)
        assertThat(NotificationParser.parse("기안자: 홍길동\n법인카드 결제 정산 54,000원", receivedAt)).isEqualTo(expected)

        // 카카오톡으로 오는 카드사 알림톡은 그대로 결제
        val p = NotificationParser.parse("신한카드(1234)승인 홍*동 12,500원 11/29 12:34 스타벅스강남점", receivedAt, "com.kakao.talk") as ParseResult.Payment
        assertThat(p.amount).isEqualByComparingTo("12500")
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
    fun `가맹점 줄이 없어도 누적금액 줄은 가맹점이 아니다`() {
        val p = payment("신한카드(1234)승인 홍*동 9,000원 11/29 12:00 김밥천국\n누적금액: 660,625원")

        assertThat(p.merchant).isEqualTo("김밥천국")
    }

    @Test
    fun `여러 줄 문자 (KB 형식)`() {
        val p = payment("[Web발신]\nKB국민카드1*2*승인\n홍*동님\n8,000원 일시불\n11/29 12:34\nGS25역삼점\n누적 345,000원")

        assertThat(p.amount).isEqualByComparingTo("8000")
        assertThat(p.merchant).isEqualTo("GS25역삼점")
        assertThat(p.paymentMethod).isEqualTo("KB국민카드(1*2*)")
        assertThat(p.paidAt).isEqualTo(at(11, 29, 12, 34))
    }

    @Test
    fun `할부 · 가맹점명 띄어쓰기`() {
        val p = payment("삼성카드 승인 홍*동님 1,250,000원 03개월 11/28 21:05 쿠팡 주식회사")

        assertThat(p.amount).isEqualByComparingTo("1250000")
        assertThat(p.installmentMonths).isEqualTo(3)
        assertThat(p.merchant).isEqualTo("쿠팡 주식회사")
        assertThat(p.paidAt).isEqualTo(at(11, 28, 21, 5))
    }

    @Test
    fun `원 없는 금액`() {
        val p = payment("현대카드 승인 1,250,000 일시불 11/29 10:00 이마트 성수점")
        assertThat(p.amount).isEqualByComparingTo("1250000")
        assertThat(p.merchant).isEqualTo("이마트 성수점")

        assertThat(payment("BC카드 승인 8000 일시불 GS25").amount).isEqualByComparingTo("8000")
    }

    @Test
    fun `간편결제 앱 푸시`() {
        val p = payment("카카오페이\n결제 완료\n4,500원 · 메가커피 역삼점")

        assertThat(p.amount).isEqualByComparingTo("4500")
        assertThat(p.merchant).isEqualTo("메가커피 역삼점")
        assertThat(p.paymentMethod).isEqualTo("카카오페이")
        // 시각이 없으면 받은 시각
        assertThat(p.paidAt).isEqualTo(receivedAt)
    }

    @Test
    fun `해외 결제`() {
        val p = payment("현대카드 해외승인 홍*동 USD 12.99 11/29 03:10 NETFLIX.COM")

        assertThat(p.currency).isEqualTo("USD")
        assertThat(p.amount).isEqualByComparingTo("12.99")
        assertThat(p.merchant).isEqualTo("NETFLIX.COM")
    }

    @Test
    fun `승인 취소`() {
        val p = payment("신한카드(1234)승인취소 홍*동 12,500원 11/29 13:00 스타벅스강남점")

        assertThat(p.kind).isEqualTo(PaymentKind.CANCEL)
        assertThat(p.amount).isEqualByComparingTo("12500")
        assertThat(p.merchant).isEqualTo("스타벅스강남점")
    }

    @Test
    fun `실제 원문 - 하나 체크카드 문자 (삼성 문자 앱, 첫 줄은 연락처 이름)`() {
        // 문자 앱이 연락처 이름 앞뒤에 보이지 않는 방향 제어 문자(U+2068, U+2069)를 붙인다
        val p = payment("⁨하나카드⁩\n[Web발신]\n하나0*3*체크승인 김*현 21,000원11/29 17:13 쿠팡이츠")

        assertThat(p.amount).isEqualByComparingTo("21000")
        assertThat(p.paidAt).isEqualTo(at(11, 29, 17, 13))
        assertThat(p.merchant).isEqualTo("쿠팡이츠")
        assertThat(p.paymentMethod).isEqualTo("하나카드(0*3*)")
    }

    @Test
    fun `연락처에 없는 번호라 첫 줄이 없어도 카드사 + 끝자리로 결제수단을 읽는다`() {
        assertThat(payment("[Web발신]\n하나0*3*체크승인 김*현 21,000원11/29 17:13 쿠팡이츠").paymentMethod).isEqualTo("하나카드(0*3*)")
        assertThat(payment("신한1234승인 홍*동 9,000원 11/29 12:00 김밥천국").paymentMethod).isEqualTo("신한카드(1234)")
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
        ],
    )
    fun `결제가 아닌 알림`(body: String) {
        assertThat(NotificationParser.parse(body, receivedAt)).isInstanceOf(ParseResult.NotPayment::class.java)
    }

    @Test
    fun `금액이나 가맹점을 못 찾으면 실패로 남긴다`() {
        assertThat(NotificationParser.parse("신한카드 승인 완료", receivedAt)).isEqualTo(ParseResult.Failure("금액을 찾지 못함"))
        assertThat(NotificationParser.parse("신한카드(1234)승인 12,500원 11/29 12:34", receivedAt)).isEqualTo(ParseResult.Failure("가맹점을 찾지 못함"))
    }

    @Test
    fun `은행 출금 알림은 받는 쪽을 가맹점, 출금 계좌를 결제수단으로 읽는다 (입금은 결제가 아님)`() {
        val toPerson = payment("출금\n400,000원 홍길동 입출금(1234)\r\n11.29 11:21")
        assertThat(toPerson.withdrawal).isTrue()
        assertThat(toPerson.merchant).isEqualTo("홍길동")
        assertThat(toPerson.paymentMethod).isEqualTo("입출금(1234)")
        assertThat(toPerson.amount).isEqualByComparingTo("400000")
        assertThat(toPerson.paidAt).isEqualTo(at(11, 29, 11, 21))

        val toAccount = payment("출금\n1,090,980원 110123456789 입출금(1234)\n11.29 06:00")
        assertThat(toAccount.merchant).isEqualTo("110123456789")
        assertThat(toAccount.amount).isEqualByComparingTo("1090980")

        assertThat(NotificationParser.parse("입금\n2,000,000원 주식회사가나 입출금(1234)\n11.29 09:00", receivedAt)).isInstanceOf(ParseResult.NotPayment::class.java)
        // 카드 결제는 출금이 아니다
        assertThat(payment("하나카드\n[Web발신]\n하나0*3*체크승인 김*현 4,000원11/29 12:34 순김밥").withdrawal).isFalse()
    }

    @Test
    fun `누적 · 잔액은 금액이 아니다`() {
        val p = payment("우리카드 체크 승인 잔액 1,000,000원 3,300원 11/29 12:00 버스")

        assertThat(p.amount).isEqualTo(BigDecimal("3300"))
        assertThat(p.merchant).isEqualTo("버스")
    }
}
