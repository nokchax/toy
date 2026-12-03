package com.nokchax.toy.common.ledger

import java.math.BigDecimal
import java.time.DateTimeException
import java.time.ZonedDateTime

/**
 * 결제 알림 원문 → 결제 정보.
 *
 * 카드사마다 형식이 달라서 형식별로 맞추지 않고, 공통으로 나오는 요소를 찾는다.
 * 승인/취소 · 금액 · 날짜와 시각 · 카드 · 할부를 찾아 지우고, 남은 글자 중 마지막 덩어리를 가맹점으로 본다
 * (카드 알림은 대부분 가맹점이 시각 뒤, 누적 금액 앞에 온다).
 * 형식이 안 맞으면 Failure 로 원문을 남기고, 파서를 고친 뒤 다시 처리한다.
 */
object NotificationParser {

    /** 결제 알림이 아닌 것. 승인 문구가 있어도 안내 · 청구 · 거절 등은 결제가 아니다 */
    private val NOT_PAYMENT = listOf(
        Regex("""[(\[]광고[)\]]""") to "광고",
        // "청구할인" 은 결제 알림에도 나오므로 청구 뒤에 오는 말까지 본다
        Regex("""결제\s*예정|결제일|청구\s*(금액|예정|서|내역)|명세서|납부""") to "청구 · 결제 예정 안내",
        Regex("""거절|실패|오류|불가|비밀번호""") to "승인 거절 · 오류 안내",
        // 회사 전자결재 알림 ("결재 문서가 승인완료", 정산서 금액). 어느 앱에서 오든 결제가 아니다
        Regex("""전자결재시스템|결재 문서|기안자""") to "전자결재 알림",
    )

    /**
     * 결제 알림을 보내지 않는 메신저 · 협업 앱 (폰이 보낸 앱 이름). 대화 · 공지에 "법인카드", "승인" 같은 말이 섞여 결제로 읽히는 것을 막는다.
     * 카카오톡은 넣지 않는다 (카드사 알림톡이 카카오톡으로 온다)
     */
    private val CHAT_APPS = setOf(
        "com.Slack",
        "org.telegram.messenger",
        "com.discord",
        "jp.naver.line.android",
        "com.microsoft.teams",
        "com.whatsapp",
        "com.facebook.orca",
        "com.google.android.apps.dynamite",
    )
    private val PAYMENT_WORD = Regex("""승인|결제|사용""")

    /** 출금 알림: 첫 줄 "출금", 다음 줄 "금액원 받는쪽 계좌이름(끝자리)" */
    private val WITHDRAWAL = Regex("""^\s*출금\s*\n\s*(\d{1,3}(?:,\d{3})+|\d+)\s?원\s+(\S.*?)\s+([가-힣A-Za-z]+\([\d*]{3,4}\))\s*$""", RegexOption.MULTILINE)
    private val CANCEL_WORD = Regex("""취소""")

    /** 금액이 아닌 숫자 앞에 붙는 말 (누적 · 잔액 · 한도 · 포인트) */
    private val NOT_AMOUNT_PREFIX = Regex("""(누적|잔액|잔여|한도|포인트|적립)[가-힣]{0,4}\s*:?\s*$""")

    /** 카드사 앱 알림처럼 항목 이름이 붙은 줄 ("- 가맹점명: 네이버페이"). 있으면 이 값을 가맹점으로 쓴다 */
    private val LABELED_MERCHANT = Regex("""가맹점(?:명)?\s*[:：]\s*([^\n]+)""")

    /** 토스 앱 알림처럼 "카드 ・ 가맹점(일시불)" 로 오는 줄 (Mr.Life ・ 무신사(일시불)). 아래 줄의 안내 문구(포인트 적립 가능)를 가맹점으로 읽지 않게 이 줄을 먼저 본다 */
    private val DOT_MERCHANT = Regex("""^\s*([^\n・·]+?)\s*[・·]\s*([^\n・·(]+?)\s*\((?:일시불|\d{1,2}\s?개월)\)""", RegexOption.MULTILINE)
    private val KRW = Regex("""(?<![\d,.])(\d{1,3}(?:,\d{3})+|\d+)\s?원""")
    private val FOREIGN = Regex("""(USD|JPY|EUR|CNY|GBP|HKD|SGD|AUD|CAD)\s?(\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:\.\d+)?)|(\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:\.\d+)?)\s?(USD|JPY|EUR|CNY|GBP|HKD|SGD|AUD|CAD|달러)""")

    /** 원이 없는 금액: 쉼표 금액, 또는 날짜 · 시각 · 카드번호에 붙지 않은 세 자리 이상 숫자 */
    private val BARE = Regex("""(?<![\d/:(*.,])(\d{1,3}(?:,\d{3})+|\d{3,})(?![\d/:)*.,]|\s?개월|\s?년)""")

    private val DATE_TIME = Regex("""(\d{1,2})[/.-](\d{1,2})\s*(\d{1,2}):(\d{2})""")
    private val KOREAN_DATE_TIME = Regex("""(\d{1,2})월\s*(\d{1,2})일\s*(\d{1,2}):(\d{2})""")
    private val INSTALLMENT = Regex("""(\d{1,2})\s?개월""")

    private val CARD = Regex("""([가-힣A-Za-z]{1,10}카드)\s*\(?([\d*]{3,4})?\)?""")

    /** "카드" 없이 카드사 이름 + 끝자리로 오는 문자 (하나0*3*체크승인, 신한1234승인) */
    private val ISSUER_WITH_DIGITS = Regex("""(KB국민|NH농협|IBK기업|SC제일|카카오뱅크|토스뱅크|케이뱅크|하나|신한|삼성|현대|롯데|우리|국민|농협|씨티|비씨|BC|KB|IBK)\s*\(?([\d*]{4})\)?""")

    /** 문자 앱이 연락처 이름 앞뒤에 붙이는 방향 제어 문자 등 보이지 않는 글자 */
    val INVISIBLE = Regex("""[​-‏‪-‮⁦-⁩]""")
    private val PAY_APP = Regex("""카카오페이|네이버페이|토스페이|페이코|PAYCO|삼성페이|SSG페이|스마일페이|쿠페이""")

    /** 가맹점을 찾기 전에 지우는 것들 */
    private val NOISE = listOf(
        Regex("""\[[^\]]*]"""), // [Web발신], [테스트] 같은 머리말
        Regex("""(누적|잔액|잔여|한도|포인트|적립)[가-힣]{0,4}\s*:?\s*[\d,]+\s?원?"""), // 누적 · 누적금액: 660,625원
        Regex("""[가-힣]{1,3}\*[가-힣*]{0,2}\s?님?"""), // 홍*동님
        Regex("""\d{1,2}[/.-]\d{1,2}(\s*\d{1,2}:\d{2}(:\d{2})?)?"""),
        Regex("""\d{1,2}월\s*\d{1,2}일(\s*\d{1,2}:\d{2})?"""),
        Regex("""\d{1,2}:\d{2}"""),
        Regex("""일시불|할부|\d{1,2}\s?개월"""),
        Regex("""승인\s*취소|취소|승인|결제\s*완료|결제|완료|사용|체크|신용|해외|국내"""),
        Regex("""\(\s*\)"""),
    )
    private val SEPARATOR = '\u0000'
    private val EDGE = Regex("""^[\s()\[\]<>·:/,.|~\-]+|[\s()\[\]<>·:/,.|~\-]+$""")
    private val LETTER = Regex("""[가-힣A-Za-z]""")

    /** sender: 알림을 보낸 앱 (폰이 X-Source-App 으로 보낸다). 메신저 앱이면 결제가 아니다 */
    fun parse(raw: String, receivedAt: ZonedDateTime, sender: String? = null): ParseResult {
        if (sender != null && CHAT_APPS.any { it.equals(sender, ignoreCase = true) }) return ParseResult.NotPayment("메신저 앱 알림 ($sender)")
        val body = INVISIBLE.replace(raw, "")
        NOT_PAYMENT.firstOrNull { (regex, _) -> regex.containsMatchIn(body) }?.let { return ParseResult.NotPayment(it.second) }
        withdrawal(body, receivedAt)?.let { return it }
        if (!PAYMENT_WORD.containsMatchIn(body)) return ParseResult.NotPayment("승인 · 결제 문구가 없음")

        val (amount, currency, amountText) = findAmount(body) ?: return ParseResult.Failure("금액을 찾지 못함")
        val method = findPaymentMethod(body)
        val merchant = findMerchant(body, listOfNotNull(amountText, method?.second))
            ?: return ParseResult.Failure("가맹점을 찾지 못함")

        return ParseResult.Payment(
            kind = if (CANCEL_WORD.containsMatchIn(body)) PaymentKind.CANCEL else PaymentKind.APPROVAL,
            amount = amount,
            currency = currency,
            paidAt = findPaidAt(body, receivedAt) ?: receivedAt,
            merchant = merchant,
            paymentMethod = method?.first,
            installmentMonths = if (body.contains("일시불")) 0 else INSTALLMENT.find(body)?.groupValues?.get(1)?.toInt() ?: 0,
        )
    }

    /**
     * 은행 앱의 출금 알림 (신한 SOL: "출금 / 400,000원 받는사람 입출금(1234) / 12.03 11:21"). 받는 쪽(사람 이름 · 계좌번호)을 가맹점으로,
     * 출금 계좌("입출금(1234)")를 결제수단으로 읽는다. 기록할지는 LedgerIngestService 가 정한다 (출금 기록으로 정한 상대만)
     */
    private fun withdrawal(body: String, receivedAt: ZonedDateTime): ParseResult.Payment? {
        val m = WITHDRAWAL.find(body.replace("\r", "")) ?: return null
        val (amount, counterparty, account) = m.destructured
        return ParseResult.Payment(
            kind = PaymentKind.APPROVAL,
            amount = BigDecimal(amount.replace(",", "")),
            currency = "KRW",
            paidAt = findPaidAt(body, receivedAt) ?: receivedAt,
            merchant = counterparty.trim(),
            paymentMethod = account,
            installmentMonths = 0,
            withdrawal = true,
        )
    }

    /** (금액, 통화, 원문에서 찾은 글자) */
    private fun findAmount(body: String): Triple<BigDecimal, String, String>? {
        fun allowed(match: MatchResult) = !NOT_AMOUNT_PREFIX.containsMatchIn(body.substring(0, match.range.first))

        FOREIGN.findAll(body).firstOrNull(::allowed)?.let { m ->
            val code = m.groupValues[1].ifEmpty { m.groupValues[4] }.let { if (it == "달러") "USD" else it }
            val number = m.groupValues[2].ifEmpty { m.groupValues[3] }
            return Triple(BigDecimal(number.replace(",", "")), code, m.value)
        }
        val match = KRW.findAll(body).firstOrNull(::allowed) ?: BARE.findAll(body).firstOrNull(::allowed) ?: return null
        return Triple(BigDecimal(match.groupValues[1].replace(",", "")), "KRW", match.value)
    }

    /**
     * (저장할 이름, 원문에서 찾은 글자). 카드면 "신한카드(1234)".
     * 끝자리가 있는 카드를 먼저 찾는다. 첫 줄의 "하나카드" 는 문자 앱이 붙인 발신자(연락처) 이름일 수 있어서,
     * 본문의 "하나0*3*" 처럼 끝자리가 있는 쪽이 더 정확하다.
     */
    private fun findPaymentMethod(body: String): Pair<String, String>? {
        CARD.findAll(body).firstOrNull { it.groupValues[2].isNotEmpty() }?.let { m ->
            return "${m.groupValues[1]}(${m.groupValues[2]})" to m.value
        }
        ISSUER_WITH_DIGITS.find(body)?.let { m ->
            return "${m.groupValues[1]}카드(${m.groupValues[2]})" to m.value
        }
        CARD.find(body)?.let { return it.groupValues[1] to it.value }
        dotLine(body)?.let { return it.groupValues[1].trim() to it.groupValues[1] }
        return PAY_APP.find(body)?.let { it.value to it.value }
    }

    private fun findPaidAt(body: String, receivedAt: ZonedDateTime): ZonedDateTime? {
        val m = DATE_TIME.find(body) ?: KOREAN_DATE_TIME.find(body) ?: return null
        val (month, day, hour, minute) = m.destructured
        return try {
            val candidate = receivedAt.withMonth(month.toInt()).withDayOfMonth(day.toInt())
                .withHour(hour.toInt()).withMinute(minute.toInt()).withSecond(0).withNano(0)
            // 12/31 결제 알림을 1/1 에 받은 경우 작년이다
            if (candidate.isAfter(receivedAt.plusDays(1))) candidate.minusYears(1) else candidate
        } catch (e: DateTimeException) {
            null
        }
    }

    /** "카드 ・ 가맹점(일시불)" 줄. 가맹점 자리가 금액이면 (다른 형식의 "· 12,500원(일시불)") 쓰지 않는다 */
    private fun dotLine(body: String): MatchResult? = DOT_MERCHANT.find(body)
        ?.takeIf { m -> m.groupValues.drop(1).all { LETTER.containsMatchIn(it) && !KRW.containsMatchIn(it) } }

    /** 아는 요소를 모두 지우고 남은 덩어리 중 마지막. 글자가 하나도 없으면 null */
    private fun findMerchant(body: String, found: List<String>): String? {
        LABELED_MERCHANT.find(body)?.let { match ->
            EDGE.replace(match.groupValues[1], "").replace(Regex("""\s+"""), " ").takeIf { it.isNotEmpty() }?.let { return it }
        }
        dotLine(body)?.let { return it.groupValues[2].trim() }
        var text = body.replace("\r", "")
        found.forEach { text = text.replace(it, SEPARATOR.toString()) }
        NOISE.forEach { text = it.replace(text, SEPARATOR.toString()) }
        return text.split(SEPARATOR, '\n', '·', '|')
            .map { EDGE.replace(it, "").replace(Regex("""\s+"""), " ") }
            .lastOrNull { it.length >= 2 && LETTER.containsMatchIn(it) }
    }
}

sealed interface ParseResult {
    data class Payment(
        val kind: PaymentKind,
        val amount: BigDecimal,
        val currency: String,
        val paidAt: ZonedDateTime,
        val merchant: String,
        val paymentMethod: String?,
        val installmentMonths: Int,
        /** 은행 출금 알림 (merchant 는 받는 쪽). 출금 기록으로 정한 상대일 때만 결제로 넣는다 */
        val withdrawal: Boolean = false,
    ) : ParseResult

    /** 결제 알림이 아님 (광고, 청구 안내 등) */
    data class NotPayment(val reason: String) : ParseResult

    /** 결제 알림 같지만 읽지 못함. 파서를 고친 뒤 다시 처리한다 */
    data class Failure(val reason: String) : ParseResult
}

enum class PaymentKind {
    APPROVAL,
    CANCEL,
}
