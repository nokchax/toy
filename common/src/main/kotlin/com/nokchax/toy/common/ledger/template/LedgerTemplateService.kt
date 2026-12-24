package com.nokchax.toy.common.ledger.template

import com.nokchax.toy.common.domain.ledger.LedgerNotificationTemplate
import com.nokchax.toy.common.domain.ledger.LedgerNotificationTemplateRepository
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.ledger.ingest.LedgerNotFoundException
import com.nokchax.toy.common.ledger.parse.InvalidTemplateException
import com.nokchax.toy.common.ledger.parse.TemplateRule
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class LedgerTemplateService(
    private val templateRepository: LedgerNotificationTemplateRepository,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}

    @Transactional(readOnly = true)
    fun templates(): List<TemplateView> = templateRepository.findAllByOrderById().map(TemplateView::of)

    @Transactional
    fun addTemplate(name: String, pattern: String, fieldMappings: String?, isPayment: Boolean, sample: String?): TemplateView {
        val rule = TemplateRule.of(0, name, pattern, fieldMappings, isPayment)
        sample?.let { TemplatePreview.of(rule, it, clock.now()) }
        templateRepository.findFirstByPattern(rule.template.pattern)?.let { throw InvalidTemplateException.duplicate(it.id, it.name) }
        val saved = templateRepository.save(LedgerNotificationTemplate(name.trim().ellipsis(LedgerNotificationTemplate.NAME_LENGTH), rule.template.pattern, TemplateRule.formatMappings(rule.mappings), isPayment))
        log.info { "알림 템플릿 추가: #${saved.id} ${saved.name}" }
        return TemplateView.of(saved)
    }

    @Transactional
    fun deleteTemplate(id: Long): TemplateView {
        val template = templateRepository.findById(id).orElse(null) ?: throw LedgerNotFoundException.template(id)
        templateRepository.delete(template)
        log.info { "알림 템플릿 삭제: #$id ${template.name}" }
        return TemplateView.of(template)
    }
}
