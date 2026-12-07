package com.nokchax.toy.common.ledger.parse

import com.nokchax.toy.common.domain.ledger.LedgerNotificationTemplate
import java.time.ZonedDateTime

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
    init {
        REQUIRED_FIELDS.firstOrNull { isPayment && !has(it) }?.let { throw InvalidTemplateException.missingVariable(it) }
    }

    fun valueOf(field: String, values: Map<String, String>): String? = (mappings[field]?.let { interpolate(it, values) } ?: values[field])?.trim()?.ifEmpty { null }

    fun readSample(body: String, receivedAt: ZonedDateTime): ParseResult.Payment? {
        val values = template.match(body) ?: throw TemplateMismatchException.notMatched()
        if (!isPayment) return null
        val result = NotificationParser.read(this, values, NotificationTemplate.normalize(body), receivedAt)
        (result as? ParseResult.Failure)?.let { throw TemplateMismatchException.unreadable(it.reason) }
        return result as? ParseResult.Payment ?: throw TemplateMismatchException.noPayment()
    }

    private fun has(field: String): Boolean = template.variable(field) != null || field in mappings

    /** "하나카드({card})" → "하나카드(1*2*)". 없는 변수는 빈 글자 */
    private fun interpolate(text: String, values: Map<String, String>): String = PLACEHOLDER.replace(text) { values[it.groupValues[1]] ?: "" }

    companion object {
        val FIELDS = setOf("amount", "merchant", "paymentMethod", "installments", "datetime", "currency", "kind", "withdrawal")
        private val REQUIRED_FIELDS = listOf("amount", "merchant")
        private val PLACEHOLDER = Regex("""\{([A-Za-z][A-Za-z0-9]*)}""")

        /** 잘못된 템플릿이면 BotException */
        fun of(id: Long, name: String, pattern: String, fieldMappings: String?, isPayment: Boolean): TemplateRule = TemplateRule(id, name, NotificationTemplate.compile(pattern), parseMappings(fieldMappings), isPayment)

        /** DB 템플릿 → 맞춰 볼 규칙. 잘못 저장된 템플릿이면 BotException */
        fun from(template: LedgerNotificationTemplate): TemplateRule = of(template.id, template.name, template.pattern, template.fieldMappings, template.isPayment)

        /** "key=value" 줄들 → map. 모르는 key 면 BotException */
        fun parseMappings(text: String?): Map<String, String> = text.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }.associate(::mapping)

        fun formatMappings(mappings: Map<String, String>): String? = mappings.entries.joinToString("\n") { "${it.key}=${it.value}" }.ifEmpty { null }

        private fun mapping(line: String): Pair<String, String> {
            val key = line.substringBefore('=').trim()
            if (!line.contains('=') || key !in FIELDS) throw InvalidTemplateException.invalidMapping(FIELDS, line)
            return key to line.substringAfter('=').trim()
        }
    }
}
