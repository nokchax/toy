package com.nokchax.toy.common.ledger.parse

import com.nokchax.toy.common.domain.ledger.Category
import java.math.BigDecimal
import java.time.DateTimeException
import java.time.ZonedDateTime

object NotificationParser {
    private val PAYMENT_WORD = Regex("""승인|결제|사용|(?<!입)출금""")
    private val INSTALLMENT = Regex("""(\d{1,2})\s?개월""")
    private val DATE_TIME = Regex("""(\d{1,2})[/.-](\d{1,2})\s*(\d{1,2}):(\d{2})""")
    private val KOREAN_DATE_TIME = Regex("""(\d{1,2})월\s*(\d{1,2})일\s*(\d{1,2}):(\d{2})""")
    private val EDGE = Regex("""^[\s()\[\]<>·:/,.|~\-]+|[\s()\[\]<>·:/,.|~\-]+$""")
    private val SPACES = Regex("""\s+""")
    private val CURRENCY_CODE = Regex("""[A-Z]{3}""")
    private val NUMBER = Regex("""\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:\.\d+)?""")

    private const val TEST_MARK = "[테스트]"

    fun parse(raw: String, receivedAt: ZonedDateTime, sender: String?, filters: List<NotificationFilter>, templates: List<TemplateRule>): ParseResult {
        filters.firstNotNullOfOrNull { it.reject(sender) }?.let { return ParseResult.NotPayment(it) }
        val body = NotificationTemplate.normalize(raw)
        templates.firstNotNullOfOrNull { rule -> rule.template.match(body)?.let { rule to it } }
            ?.let { (rule, values) -> return readMatched(rule, values, body, receivedAt) }
        return unknownFormat(body)
    }

    fun read(rule: TemplateRule, values: Map<String, String>, body: String, receivedAt: ZonedDateTime): ParseResult {
        fun field(name: String): String? = rule.valueOf(name, values)

        val amountText = field("amount") ?: return ParseResult.Failure.noAmount(rule.id)
        val amount = amountText.replace(",", "").toBigDecimalOrNull() ?: return ParseResult.Failure.unreadableAmount(amountText, rule.id)
        val merchant = field("merchant")?.let(::cleanMerchant) ?: return ParseResult.Failure.noMerchant(rule.id)
        val kind = PaymentKind.of(field("kind"))
        return ParseResult.Payment(
            kind = kind,
            amount = amount,
            currency = currency(field("currency") ?: rule.template.variable("amount")?.hint),
            paidAt = field("datetime")?.takeIf { kind != PaymentKind.REFUND }?.let { paidAt(it, receivedAt) } ?: receivedAt,
            merchant = merchant,
            paymentMethod = field("paymentMethod")?.removePrefix(TEST_MARK),
            installmentMonths = installments(field("installments") ?: body),
            withdrawal = field("withdrawal").equals("true", ignoreCase = true),
            templateId = rule.id,
            cumulative = field("cumulative")?.let(::cumulative),
            category = field("category")?.let(Category::parse),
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

    private fun cumulative(text: String): BigDecimal? = NUMBER.find(text)?.value?.replace(",", "")?.toBigDecimalOrNull()

    private fun installments(text: String): Int {
        if (text.contains("일시불")) return 0
        return INSTALLMENT.find(text)?.groupValues?.get(1)?.toInt() ?: 0
    }

    private fun paidAt(text: String, receivedAt: ZonedDateTime): ZonedDateTime? {
        val (month, day, hour, minute) = (DATE_TIME.find(text) ?: KOREAN_DATE_TIME.find(text))?.destructured ?: return null
        val candidate = sameYear(receivedAt, month.toInt(), day.toInt(), hour.toInt(), minute.toInt()) ?: return null
        if (candidate.isAfter(receivedAt.plusDays(1))) return candidate.minusYears(1)
        return candidate
    }

    private fun sameYear(receivedAt: ZonedDateTime, month: Int, day: Int, hour: Int, minute: Int): ZonedDateTime? = try {
        receivedAt.withMonth(month).withDayOfMonth(day).withHour(hour).withMinute(minute).withSecond(0).withNano(0)
    } catch (_: DateTimeException) {
        null
    }
}

private enum class NotPaymentSign(
    val regex: Regex,
    val reason: String,
) {
    AD(Regex("""[(\[]광고[)\]]"""), "광고"),
    BILLING(Regex("""결제\s*예정|결제일|청구\s*(금액|예정|서|내역)|명세서|납부"""), "청구 · 결제 예정 안내"),
    DECLINED(Regex("""거절|실패|오류|불가|비밀번호"""), "승인 거절 · 오류 안내"),
    ;

    companion object {
        fun find(body: String): NotPaymentSign? = entries.firstOrNull { it.regex.containsMatchIn(body) }
    }
}
