package com.nokchax.toy.common.ledger

import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterType
import com.nokchax.toy.common.exception.botError
import java.math.BigDecimal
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

    /** 결제 알림이 아닌 것. 승인 문구가 있어도 안내 · 청구 · 거절 등은 결제가 아니다 (맞는 템플릿이 없을 때만 본다) */
    private val NOT_PAYMENT = listOf(
        Regex("""[(\[]광고[)\]]""") to "광고",
        // "청구할인" 은 결제 알림에도 나오므로 청구 뒤에 오는 말까지 본다
        Regex("""결제\s*예정|결제일|청구\s*(금액|예정|서|내역)|명세서|납부""") to "청구 · 결제 예정 안내",
        Regex("""거절|실패|오류|불가|비밀번호""") to "승인 거절 · 오류 안내",
    )

    /** 결제 같은 알림인지. 계좌 이름 "입출금" 은 출금이 아니다 */
    private val PAYMENT_WORD = Regex("""승인|결제|사용|(?<!입)출금""")

    private val INSTALLMENT = Regex("""(\d{1,2})\s?개월""")
    private val DATE_TIME = Regex("""(\d{1,2})[/.-](\d{1,2})\s*(\d{1,2}):(\d{2})""")
    private val KOREAN_DATE_TIME = Regex("""(\d{1,2})월\s*(\d{1,2})일\s*(\d{1,2}):(\d{2})""")
    private val EDGE = Regex("""^[\s()\[\]<>·:/,.|~\-]+|[\s()\[\]<>·:/,.|~\-]+$""")
    private val CURRENCY_CODE = Regex("""[A-Z]{3}""")

    /** 문자 앱이 연락처 이름 앞뒤에 붙이는 방향 제어 문자 등 보이지 않는 글자 */
    val INVISIBLE = Regex("""[​-‏‪-‮⁦-⁩]""")

    /**
     * sender: 알림을 보낸 앱 (폰이 X-Source-App 으로 보낸다. 직접 넣은 알림은 없을 수 있다).
     * filters: 모두 통과해야 템플릿을 맞춰 본다. templates: 맞춰 볼 템플릿, 맞춰 볼 순서대로
     */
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

    /** 템플릿이 맞은 원문에서 결제 정보를 꺼낸다. field_mappings 값이 변수 값보다 먼저다 */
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

    /** "하나카드({card})" → "하나카드(1*2*)". 없는 변수는 빈 글자 */
    private fun interpolate(text: String, values: Map<String, String>): String = Regex("""\{([A-Za-z][A-Za-z0-9]*)}""").replace(text) { values[it.groupValues[1]] ?: "" }

    private fun currency(text: String?): String = when {
        text == null || text == "원" || text.equals("krw", ignoreCase = true) -> "KRW"
        text == "달러" -> "USD"
        CURRENCY_CODE.matches(text.uppercase()) -> text.uppercase()
        else -> "KRW"
    }

    /** "일시불" → 0, "3개월" → 3. 템플릿에 할부가 없으면 원문에서 "N개월" 을 찾는다 */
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

/** 템플릿 앞의 필터 하나 (DB 의 ledger_notification_filters 를 읽은 것) */
data class NotificationFilter(
    val type: LedgerNotificationFilterType,
    val values: List<String>,
) {
    /** 걸리면 이유, 통과하면 null. 보낸 앱이 없는 알림(직접 넣은 것)은 보낸 앱 필터를 통과한다 */
    fun reject(sender: String?): String? {
        if (sender == null) return null
        val listed = values.any { it.equals(sender, ignoreCase = true) }
        return when (type) {
            LedgerNotificationFilterType.SENDER -> if (listed) null else "받는 앱이 아님 ($sender)"
            LedgerNotificationFilterType.SENDER_EXCLUDE -> if (listed) "거르는 앱의 알림 ($sender)" else null
        }
    }
}

/**
 * 맞춰 볼 템플릿 하나 (DB 의 ledger_notification_templates 를 읽은 것).
 * mappings: 결제 필드 → 고정값 또는 "{변수}" 조합 (merchant, paymentMethod, currency, kind, installments, withdrawal, amount, datetime)
 */
data class TemplateRule(
    val id: Long,
    val name: String,
    val template: NotificationTemplate,
    val mappings: Map<String, String>,
    val isPayment: Boolean,
) {
    companion object {
        val FIELDS = setOf("amount", "merchant", "paymentMethod", "installments", "datetime", "currency", "kind", "withdrawal")

        /** 잘못된 템플릿이면 BotException */
        fun of(id: Long, name: String, pattern: String, fieldMappings: String?, isPayment: Boolean): TemplateRule {
            val template = NotificationTemplate.compile(pattern)
            val mappings = parseMappings(fieldMappings)
            if (isPayment && template.variable("amount") == null && "amount" !in mappings) botError("결제 템플릿에는 {amount} 가 있어야 한다옹")
            if (isPayment && template.variable("merchant") == null && "merchant" !in mappings) botError("결제 템플릿에는 {merchant} 가 있어야 한다옹")
            return TemplateRule(id, name, template, mappings, isPayment)
        }

        /** "key=value" 줄들 → map. 모르는 key 면 BotException */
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
        /** 은행 출금 알림 (merchant 는 받는 쪽). 출금 기록으로 정한 상대일 때만 결제로 넣는다 */
        val withdrawal: Boolean = false,
        /** 읽은 템플릿 */
        val templateId: Long? = null,
    ) : ParseResult

    /** 결제 알림이 아님 (광고, 청구 안내, 결제가 아닌 형식의 템플릿 등) */
    data class NotPayment(val reason: String) : ParseResult

    /** 템플릿은 맞았는데 금액 · 가맹점을 읽지 못함. 템플릿을 고친 뒤 다시 처리한다 */
    data class Failure(val reason: String) : ParseResult

    /** 결제 같은데 맞는 템플릿이 없음 (새 형식). 원문은 PENDING 으로 두고 bot 이 템플릿 초안을 만들어 묻는다 */
    data object NoTemplate : ParseResult
}

enum class PaymentKind {
    APPROVAL,
    CANCEL,
}
