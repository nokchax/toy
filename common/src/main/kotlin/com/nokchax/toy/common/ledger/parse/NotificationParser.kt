package com.nokchax.toy.common.ledger.parse

import java.time.DateTimeException
import java.time.ZonedDateTime

/**
 * 결제 알림 원문 → 결제 정보. 알림 형식은 DB 의 템플릿(ledger_notification_templates)이 정한다.
 *
 * 1. 필터(ledger_notification_filters)를 모두 통과해야 한다. 걸리면 NotPayment (메신저 앱 알림 등)
 * 2. 템플릿을 순서대로 맞춰 보고, 처음 맞은 템플릿으로 읽는다 (결제가 아닌 형식이면 NotPayment)
 * 3. 맞는 템플릿이 없으면: 광고 · 청구 안내 · 거절 · 승인 문구 없음은 NotPayment, 나머지는 NoTemplate (새 형식. bot 이 Claude 로 초안을 만들어 묻는다)
 */
object NotificationParser {
    /** 결제 같은 알림인지. 계좌 이름 "입출금" 은 출금이 아니다 */
    private val PAYMENT_WORD = Regex("""승인|결제|사용|(?<!입)출금""")
    private val INSTALLMENT = Regex("""(\d{1,2})\s?개월""")
    private val DATE_TIME = Regex("""(\d{1,2})[/.-](\d{1,2})\s*(\d{1,2}):(\d{2})""")
    private val KOREAN_DATE_TIME = Regex("""(\d{1,2})월\s*(\d{1,2})일\s*(\d{1,2}):(\d{2})""")
    private val EDGE = Regex("""^[\s()\[\]<>·:/,.|~\-]+|[\s()\[\]<>·:/,.|~\-]+$""")
    private val SPACES = Regex("""\s+""")
    private val CURRENCY_CODE = Regex("""[A-Z]{3}""")

    /** 텔레그램으로 보내 본 테스트 알림의 머리표. 원문에만 남기고 결제수단에는 넣지 않는다 */
    private const val TEST_MARK = "[테스트]"

    /**
     * sender: 알림을 보낸 앱 (폰이 X-Source-App 으로 보낸다. 직접 넣은 알림은 없을 수 있다).
     * filters: 모두 통과해야 템플릿을 맞춰 본다. templates: 맞춰 볼 템플릿, 맞춰 볼 순서대로
     */
    fun parse(raw: String, receivedAt: ZonedDateTime, sender: String?, filters: List<NotificationFilter>, templates: List<TemplateRule>): ParseResult {
        filters.firstNotNullOfOrNull { it.reject(sender) }?.let { return ParseResult.NotPayment(it) }
        val body = NotificationTemplate.normalize(raw)
        templates.firstNotNullOfOrNull { rule -> rule.template.match(body)?.let { rule to it } }
            ?.let { (rule, values) -> return readMatched(rule, values, body, receivedAt) }
        return unknownFormat(body)
    }

    /** 템플릿이 맞은 원문에서 결제 정보를 꺼낸다. field_mappings 값이 변수 값보다 먼저다 */
    fun read(rule: TemplateRule, values: Map<String, String>, body: String, receivedAt: ZonedDateTime): ParseResult {
        fun field(name: String): String? = rule.valueOf(name, values)

        val amountText = field("amount") ?: return ParseResult.Failure.noAmount(rule.id)
        val amount = amountText.replace(",", "").toBigDecimalOrNull() ?: return ParseResult.Failure.unreadableAmount(amountText, rule.id)
        val merchant = field("merchant")?.let(::cleanMerchant) ?: return ParseResult.Failure.noMerchant(rule.id)
        return ParseResult.Payment(
            kind = PaymentKind.of(field("kind")),
            amount = amount,
            currency = currency(field("currency") ?: rule.template.variable("amount")?.hint),
            paidAt = field("datetime")?.let { paidAt(it, receivedAt) } ?: receivedAt,
            merchant = merchant,
            paymentMethod = field("paymentMethod")?.removePrefix(TEST_MARK),
            installmentMonths = installments(field("installments") ?: body),
            withdrawal = field("withdrawal").equals("true", ignoreCase = true),
            templateId = rule.id,
        )
    }

    private fun readMatched(rule: TemplateRule, values: Map<String, String>, body: String, receivedAt: ZonedDateTime): ParseResult {
        if (!rule.isPayment) return ParseResult.NotPayment.nonPaymentTemplate(rule)
        return read(rule, values, body, receivedAt)
    }

    private fun unknownFormat(body: String): ParseResult {
        NotPaymentSign.find(body)?.let { return ParseResult.NotPayment(it.reason) }
        if (!PAYMENT_WORD.containsMatchIn(body)) return ParseResult.NotPayment.noPaymentWord()
        return ParseResult.NoTemplate
    }

    private fun cleanMerchant(text: String): String? = EDGE.replace(text, "").replace(SPACES, " ").ifEmpty { null }

    private fun currency(text: String?): String {
        if (text == null || text == "원" || text.equals("krw", ignoreCase = true)) return "KRW"
        if (text == "달러") return "USD"
        return text.uppercase().takeIf { CURRENCY_CODE.matches(it) } ?: "KRW"
    }

    /** "일시불" → 0, "3개월" → 3. 템플릿에 할부가 없으면 원문에서 "N개월" 을 찾는다 */
    private fun installments(text: String): Int {
        if (text.contains("일시불")) return 0
        return INSTALLMENT.find(text)?.groupValues?.get(1)?.toInt() ?: 0
    }

    private fun paidAt(text: String, receivedAt: ZonedDateTime): ZonedDateTime? {
        val (month, day, hour, minute) = (DATE_TIME.find(text) ?: KOREAN_DATE_TIME.find(text))?.destructured ?: return null
        val candidate = sameYear(receivedAt, month.toInt(), day.toInt(), hour.toInt(), minute.toInt()) ?: return null
        // 12/31 결제 알림을 1/1 에 받은 경우 작년이다
        if (candidate.isAfter(receivedAt.plusDays(1))) return candidate.minusYears(1)
        return candidate
    }

    private fun sameYear(receivedAt: ZonedDateTime, month: Int, day: Int, hour: Int, minute: Int): ZonedDateTime? = try {
        receivedAt.withMonth(month).withDayOfMonth(day).withHour(hour).withMinute(minute).withSecond(0).withNano(0)
    } catch (_: DateTimeException) {
        null
    }
}

/** 결제 알림이 아닌 것. 승인 문구가 있어도 안내 · 청구 · 거절 등은 결제가 아니다 (맞는 템플릿이 없을 때만 본다) */
private enum class NotPaymentSign(
    val regex: Regex,
    val reason: String,
) {
    AD(Regex("""[(\[]광고[)\]]"""), "광고"),

    // "청구할인" 은 결제 알림에도 나오므로 청구 뒤에 오는 말까지 본다
    BILLING(Regex("""결제\s*예정|결제일|청구\s*(금액|예정|서|내역)|명세서|납부"""), "청구 · 결제 예정 안내"),
    DECLINED(Regex("""거절|실패|오류|불가|비밀번호"""), "승인 거절 · 오류 안내"),
    ;

    companion object {
        fun find(body: String): NotPaymentSign? = entries.firstOrNull { it.regex.containsMatchIn(body) }
    }
}
