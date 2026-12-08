package com.nokchax.toy.common.ledger.parse

import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterType
import java.math.BigDecimal
import java.time.ZoneId
import java.time.ZonedDateTime

object NotificationFixture {
    val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    val RECEIVED_AT: ZonedDateTime = at(11, 29, 12, 35)

    private val MIGRATION = NotificationFixture::class.java.getResource("/db/migration/V20__ledger_notification_templates.sql")!!.readText()

    private val TEMPLATE_ROW = Regex("""\('([^']*)', '([^']*)', (null|'[^']*'), '(TRUE|FALSE)'""")

    private val PATTERN_UPDATE = Regex("""set pattern\s*=\s*'([^']*)'[^;]*where name = '([^']*)'\s+and pattern = '([^']*)'""")

    private val PATTERN_UPDATES: Map<Pair<String, String>, String> = PATTERN_UPDATE
        .findAll(NotificationFixture::class.java.getResource("/db/migration/V21__ledger_template_cumulative.sql")!!.readText())
        .associate { m -> (m.groupValues[2] to m.groupValues[3]) to m.groupValues[1] }

    val SEEDED_TEMPLATES: List<TemplateRule> = TEMPLATE_ROW.findAll(MIGRATION.substringAfter("insert into ledger_notification_templates")).mapIndexed { i, m ->
        val (name, pattern, mappings, isPayment) = m.destructured
        TemplateRule.of(i + 1L, name, PATTERN_UPDATES[name to pattern] ?: pattern, mappings.takeIf { it != "null" }?.trim('\'')?.replace(", ", "\n"), isPayment == "TRUE")
    }.toList()

    val SEEDED_FILTERS: List<NotificationFilter> = listOf(
        NotificationFilter(
            LedgerNotificationFilterType.SENDER_EXCLUDE,
            Regex("""'([^']+)'""").findAll(MIGRATION.substringAfter("insert into ledger_notification_filters").substringAfter("char(10),").substringBefore("), now(6)")).map { it.groupValues[1] }.toList(),
        ),
    )

    fun at(month: Int, day: Int, hour: Int, minute: Int, year: Int = 2026): ZonedDateTime = ZonedDateTime.of(year, month, day, hour, minute, 0, 0, SEOUL)

    fun rule(pattern: String, mappings: String? = null, isPayment: Boolean = true): TemplateRule = TemplateRule.of(1, "테스트", pattern, mappings, isPayment)

    fun payment(
        amount: String,
        merchant: String,
        paymentMethod: String?,
        paidAt: ZonedDateTime = RECEIVED_AT,
        installmentMonths: Int = 0,
        kind: PaymentKind = PaymentKind.APPROVAL,
        currency: String = "KRW",
        withdrawal: Boolean = false,
        cumulative: String? = null,
    ) = ParseResult.Payment(kind, BigDecimal(amount), currency, paidAt, merchant, paymentMethod, installmentMonths, withdrawal, cumulative = cumulative?.let(::BigDecimal))
}
