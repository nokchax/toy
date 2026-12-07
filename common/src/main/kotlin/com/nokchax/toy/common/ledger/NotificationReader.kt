package com.nokchax.toy.common.ledger

import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterRepository
import com.nokchax.toy.common.domain.ledger.LedgerNotificationTemplate
import com.nokchax.toy.common.domain.ledger.LedgerNotificationTemplateRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component

@Component
class NotificationReader(
    private val templateRepository: LedgerNotificationTemplateRepository,
    private val filterRepository: LedgerNotificationFilterRepository,
) {
    private val log = KotlinLogging.logger {}

    fun read(raw: LedgerRawMessage): ParseResult = NotificationParser.parse(raw.body, raw.receivedAt, raw.sender, filters(), rules())

    fun payment(raw: LedgerRawMessage): ParseResult.Payment? = read(raw) as? ParseResult.Payment

    private fun filters(): List<NotificationFilter> = filterRepository.findAllByOrderById().map { NotificationFilter(it.type, it.values) }

    private fun rules(): List<TemplateRule> = templateRepository.findAllByOrderById().mapNotNull(::ruleOrNull)

    private fun ruleOrNull(template: LedgerNotificationTemplate): TemplateRule? = try {
        TemplateRule.from(template)
    } catch (e: InvalidTemplateException) {
        log.warn { "템플릿 #${template.id} 를 읽지 못해 건너뜀: ${e.message}" }
        null
    }
}
