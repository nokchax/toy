package com.nokchax.toy.common.ledger.ingest

import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterRepository
import com.nokchax.toy.common.domain.ledger.LedgerNotificationTemplate
import com.nokchax.toy.common.domain.ledger.LedgerNotificationTemplateRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.ledger.parse.InvalidTemplateException
import com.nokchax.toy.common.ledger.parse.NotificationFilter
import com.nokchax.toy.common.ledger.parse.NotificationParser
import com.nokchax.toy.common.ledger.parse.ParseResult
import com.nokchax.toy.common.ledger.parse.TemplateRule
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component

@Component
class NotificationReader(
    private val templateRepository: LedgerNotificationTemplateRepository,
    private val filterRepository: LedgerNotificationFilterRepository,
) {
    private val log = KotlinLogging.logger {}

    /** 원문을 지금 템플릿으로 읽는다 */
    fun read(raw: LedgerRawMessage): ParseResult = NotificationParser.parse(raw.body, raw.receivedAt, raw.sender, filters(), rules())

    fun payment(raw: LedgerRawMessage): ParseResult.Payment? = read(raw) as? ParseResult.Payment

    private fun filters(): List<NotificationFilter> = filterRepository.findAllByOrderById().map { NotificationFilter(it.type, it.values) }

    /** 맞춰 볼 템플릿 (id 순). 잘못 저장된 템플릿은 건너뛴다 */
    private fun rules(): List<TemplateRule> = templateRepository.findAllByOrderById().mapNotNull(::ruleOrNull)

    private fun ruleOrNull(template: LedgerNotificationTemplate): TemplateRule? = try {
        TemplateRule.from(template)
    } catch (e: InvalidTemplateException) {
        log.warn { "템플릿 #${template.id} 를 읽지 못해 건너뜀: ${e.message}" }
        null
    }
}
