package com.nokchax.toy.common.ledger.parse

import com.nokchax.toy.common.domain.ledger.LedgerNotificationTemplate
import com.nokchax.toy.common.function.trimToNull
import java.time.ZonedDateTime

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

    fun valueOf(field: String, values: Map<String, String>): String? = (mappings[field]?.let { interpolate(it, values) } ?: values[field]).trimToNull()

    fun readSample(body: String, receivedAt: ZonedDateTime): ParseResult.Payment? {
        val values = template.match(body) ?: throw TemplateMismatchException.notMatched()
        if (!isPayment) return null
        val result = NotificationParser.read(this, values, NotificationTemplate.normalize(body), receivedAt)
        (result as? ParseResult.Failure)?.let { throw TemplateMismatchException.unreadable(it.reason) }
        return result as? ParseResult.Payment ?: throw TemplateMismatchException.noPayment()
    }

    private fun has(field: String): Boolean = template.variable(field) != null || field in mappings

    private fun interpolate(text: String, values: Map<String, String>): String = PLACEHOLDER.replace(text) { values[it.groupValues[1]] ?: "" }

    companion object {
        val FIELDS = setOf("amount", "merchant", "paymentMethod", "installments", "datetime", "currency", "kind", "withdrawal", "cumulative")
        private val REQUIRED_FIELDS = listOf("amount", "merchant")
        private val PLACEHOLDER = Regex("""\{([A-Za-z][A-Za-z0-9]*)}""")

        fun of(id: Long, name: String, pattern: String, fieldMappings: String?, isPayment: Boolean): TemplateRule = TemplateRule(id, name, NotificationTemplate.compile(pattern), parseMappings(fieldMappings), isPayment)

        fun from(template: LedgerNotificationTemplate): TemplateRule = of(template.id, template.name, template.pattern, template.fieldMappings, template.isPayment)

        fun parseMappings(text: String?): Map<String, String> = text.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }.associate(::mapping)

        fun formatMappings(mappings: Map<String, String>): String? = mappings.entries.joinToString("\n") { "${it.key}=${it.value}" }.ifEmpty { null }

        private fun mapping(line: String): Pair<String, String> {
            val key = line.substringBefore('=').trim()
            if (!line.contains('=') || key !in FIELDS) throw InvalidTemplateException.invalidMapping(FIELDS, line)
            return key to line.substringAfter('=').trim()
        }
    }
}
