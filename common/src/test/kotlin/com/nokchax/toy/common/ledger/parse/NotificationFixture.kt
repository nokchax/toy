package com.nokchax.toy.common.ledger.parse

import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterType
import java.math.BigDecimal
import java.time.ZoneId
import java.time.ZonedDateTime

object NotificationFixture {
    val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    val RECEIVED_AT: ZonedDateTime = at(11, 29, 12, 35)

    private val MIGRATION = NotificationFixture::class.java.getResource("/db/migration/V20__ledger_notification_templates.sql")!!.readText()

    /** insert 의 (name, pattern, field_mappings, is_payment, ...) */
    private val TEMPLATE_ROW = Regex("""\('([^']*)', '([^']*)', (null|'[^']*'), '(TRUE|FALSE)'""")

    val SEEDED_TEMPLATES: List<TemplateRule> = TEMPLATE_ROW.findAll(MIGRATION.substringAfter("insert into ledger_notification_templates")).mapIndexed { i, m ->
        val (name, pattern, mappings, isPayment) = m.destructured
        TemplateRule.of(i + 1L, name, pattern, mappings.takeIf { it != "null" }?.trim('\'')?.replace(", ", "\n"), isPayment == "TRUE")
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
    ) = ParseResult.Payment(kind, BigDecimal(amount), currency, paidAt, merchant, paymentMethod, installmentMonths, withdrawal)
}
