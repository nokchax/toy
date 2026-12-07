package com.nokchax.toy.common.ledger

import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterType
import com.nokchax.toy.common.exception.botError
import java.math.BigDecimal
import java.time.DateTimeException
import java.time.ZonedDateTime

object NotificationParser {

    private val NOT_PAYMENT = listOf(
        Regex("""[(\[]광고[)\]]""") to "광고",
        // "청구할인" 은 결제 알림에도 나오므로 청구 뒤에 오는 말까지 본다
        Regex("""결제\s*예정|결제일|청구\s*(금액|예정|서|내역)|명세서|납부""") to "청구 · 결제 예정 안내",
        Regex("""거절|실패|오류|불가|비밀번호""") to "승인 거절 · 오류 안내",
    )

    // 계좌 이름 "입출금" 은 출금이 아니다
    private val PAYMENT_WORD = Regex("""승인|결제|사용|(?<!입)출금""")

    private val INSTALLMENT = Regex("""(\d{1,2})\s?개월""")
    private val DATE_TIME = Regex("""(\d{1,2})[/.-](\d{1,2})\s*(\d{1,2}):(\d{2})""")
    private val KOREAN_DATE_TIME = Regex("""(\d{1,2})월\s*(\d{1,2})일\s*(\d{1,2}):(\d{2})""")
    private val EDGE = Regex("""^[\s()\[\]<>·:/,.|~\-]+|[\s()\[\]<>·:/,.|~\-]+$""")
    private val CURRENCY_CODE = Regex("""[A-Z]{3}""")

    // 문자 앱이 연락처 이름 앞뒤에 붙이는 방향 제어 문자 등 보이지 않는 글자
    val INVISIBLE = Regex("""[​-‏‪-‮⁦-⁩]""")

    fun parse(raw: String, receivedAt: ZonedDateTime, sender: String?, filters: List<NotificationFilter>, templates: List<TemplateRule>): ParseResult {
        filters.firstNotNullOfOrNull { it.reject(sender) }?.let { return ParseResult.NotPayment(it) }
        val body = NotificationTemplate.normalize(raw)

        for (rule in templates) {
            val values = rule.template.match(body) ?: continue
            if (!rule.isPayment) return ParseResult.NotPayment("결제가 아닌 형식 (템플릿 #${rule.id} ${rule.name})")
            return read(rule, values, body, receivedAt)
        }

        NOT_PAYMENT.firstOrNull { (regex, _) -> regex.containsMatchIn(body) }?.let { return ParseResult.NotPayment(it.second) }
        if (!PAYMENT_WORD.containsMatchIn(body)) return ParseResult.NotPayment("승인 · 결제 문구가 없음")
        return ParseResult.NoTemplate
    }

    fun read(rule: TemplateRule, values: Map<String, String>, body: String, receivedAt: ZonedDateTime): ParseResult {
        fun field(name: String): String? = (rule.mappings[name]?.let { interpolate(it, values) } ?: values[name])?.trim()?.ifEmpty { null }

        val amountText = field("amount") ?: return ParseResult.Failure("금액을 찾지 못함 (템플릿 #${rule.id})")
        val amount = amountText.replace(",", "").toBigDecimalOrNull() ?: return ParseResult.Failure("금액을 읽지 못함: $amountText (템플릿 #${rule.id})")
        val merchant = field("merchant")?.let { EDGE.replace(it, "").replace(Regex("""\s+"""), " ") }?.ifEmpty { null }
            ?: return ParseResult.Failure("가맹점을 찾지 못함 (템플릿 #${rule.id})")

        return ParseResult.Payment(
            kind = if (field("kind")?.uppercase() == PaymentKind.CANCEL.name) PaymentKind.CANCEL else PaymentKind.APPROVAL,
            amount = amount,
            currency = currency(field("currency") ?: rule.template.variable("amount")?.hint),
            paidAt = field("datetime")?.let { paidAt(it, receivedAt) } ?: receivedAt,
            merchant = merchant,
            paymentMethod = field("paymentMethod"),
            installmentMonths = installments(field("installments") ?: body),
            withdrawal = field("withdrawal")?.equals("true", ignoreCase = true) == true,
            templateId = rule.id,
        )
    }

    private fun interpolate(text: String, values: Map<String, String>): String = Regex("""\{([A-Za-z][A-Za-z0-9]*)}""").replace(text) { values[it.groupValues[1]] ?: "" }

    private fun currency(text: String?): String = when {
        text == null || text == "원" || text.equals("krw", ignoreCase = true) -> "KRW"
        text == "달러" -> "USD"
        CURRENCY_CODE.matches(text.uppercase()) -> text.uppercase()
        else -> "KRW"
    }

    private fun installments(text: String): Int = if (text.contains("일시불")) 0 else INSTALLMENT.find(text)?.groupValues?.get(1)?.toInt() ?: 0

    private fun paidAt(text: String, receivedAt: ZonedDateTime): ZonedDateTime? {
        val m = DATE_TIME.find(text) ?: KOREAN_DATE_TIME.find(text) ?: return null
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
}

data class NotificationFilter(
    val type: LedgerNotificationFilterType,
    val values: List<String>,
) {
    fun reject(sender: String?): String? {
        // 보낸 앱이 없는 알림(사람이 직접 넣은 것)은 보낸 앱 필터를 통과한다
        if (sender == null) return null
        val listed = values.any { it.equals(sender, ignoreCase = true) }
        return when (type) {
            LedgerNotificationFilterType.SENDER -> if (listed) null else "받는 앱이 아님 ($sender)"
            LedgerNotificationFilterType.SENDER_EXCLUDE -> if (listed) "거르는 앱의 알림 ($sender)" else null
        }
    }
}

data class TemplateRule(
    val id: Long,
    val name: String,
    val template: NotificationTemplate,
    val mappings: Map<String, String>,
    val isPayment: Boolean,
) {
    companion object {
        val FIELDS = setOf("amount", "merchant", "paymentMethod", "installments", "datetime", "currency", "kind", "withdrawal")

        fun of(id: Long, name: String, pattern: String, fieldMappings: String?, isPayment: Boolean): TemplateRule {
            val template = NotificationTemplate.compile(pattern)
            val mappings = parseMappings(fieldMappings)
            if (isPayment && template.variable("amount") == null && "amount" !in mappings) botError("결제 템플릿에는 {amount} 가 있어야 한다옹")
            if (isPayment && template.variable("merchant") == null && "merchant" !in mappings) botError("결제 템플릿에는 {merchant} 가 있어야 한다옹")
            return TemplateRule(id, name, template, mappings, isPayment)
        }

        fun parseMappings(text: String?): Map<String, String> = text.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }.associate { line ->
            val key = line.substringBefore('=').trim()
            if (!line.contains('=') || key !in FIELDS) botError("field_mappings 는 한 줄에 key=value, key 는 ${FIELDS.joinToString()} 중 하나다옹: $line")
            key to line.substringAfter('=').trim()
        }

        fun formatMappings(mappings: Map<String, String>): String? = mappings.entries.joinToString("\n") { "${it.key}=${it.value}" }.ifEmpty { null }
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
        val withdrawal: Boolean = false,
        val templateId: Long? = null,
    ) : ParseResult

    data class NotPayment(val reason: String) : ParseResult

    data class Failure(val reason: String) : ParseResult

    data object NoTemplate : ParseResult
}

enum class PaymentKind {
    APPROVAL,
    CANCEL,
}
