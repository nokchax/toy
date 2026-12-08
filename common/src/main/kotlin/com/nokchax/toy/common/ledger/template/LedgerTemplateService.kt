package com.nokchax.toy.common.ledger.template

import com.nokchax.toy.common.domain.ledger.LedgerNotificationTemplate
import com.nokchax.toy.common.domain.ledger.LedgerNotificationTemplateRepository
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposal
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposalRepository
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposalStatus
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.ingest.LedgerNotFoundException
import com.nokchax.toy.common.ledger.parse.InvalidTemplateException
import com.nokchax.toy.common.ledger.parse.NotificationTemplate
import com.nokchax.toy.common.ledger.parse.TemplateRule
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.data.domain.Limit
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.ZonedDateTime

@Service
class LedgerTemplateService(
    private val templateRepository: LedgerNotificationTemplateRepository,
    private val proposalRepository: LedgerTemplateProposalRepository,
    private val rawMessageRepository: LedgerRawMessageRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val ingestService: LedgerIngestService,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val log = KotlinLogging.logger {}
    private val transaction = TransactionTemplate(transactionManager)

    @Transactional(readOnly = true)
    fun templates(): List<TemplateView> = templateRepository.findAllByOrderById().map(TemplateView::of)

    @Transactional
    fun addTemplate(name: String, pattern: String, fieldMappings: String?, isPayment: Boolean, sample: String?): TemplateView {
        val rule = TemplateRule.of(0, name, pattern, fieldMappings, isPayment)
        sample?.let { TemplatePreview.of(rule, it, ZonedDateTime.now(clock)) }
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

    @Transactional(readOnly = true)
    fun draftTargets(limit: Int = BATCH): List<DraftTarget> = rawMessageRepository.findDraftTargets(Limit.of(limit)).map(DraftTarget::of)

    @Transactional
    fun saveDraft(rawMessageId: Long, draft: TemplateDraft): ProposalView? = withLogFields(LogFields.RAW_MESSAGE_ID to rawMessageId) {
        val raw = rawMessageRepository.findById(rawMessageId).orElseThrow()
        if (!awaitsDraft(raw)) return@withLogFields null
        draftError(raw, draft)?.let { return@withLogFields saveMismatchedDraft(raw, it) }
        saveProposal(raw, draft)
    }

    @Transactional
    fun failDraft(rawMessageId: Long, reason: String): ProposalView? {
        val raw = rawMessageRepository.findById(rawMessageId).orElseThrow()
        if (!awaitsDraft(raw)) return null
        raw.markFailed("새 형식인데 템플릿 초안을 만들지 못함: $reason")
        return proposalRepository.save(LedgerTemplateProposal.failed(raw.chatId, raw.id, reason)).view(raw)
    }

    @Transactional(readOnly = true)
    fun toAsk(): List<ProposalView> = proposalRepository.findTop10ByStatusOrderById(LedgerTemplateProposalStatus.DRAFTED).map { it.view() }

    @Transactional
    fun markAsked(proposalId: Long, messageId: Int) {
        proposalRepository.findById(proposalId).orElseThrow().takeIf { it.status == LedgerTemplateProposalStatus.DRAFTED }?.asked(messageId)
    }

    @Transactional(readOnly = true)
    fun openProposals(chatId: Long): List<ProposalView> = proposalRepository.findTop20ByChatIdAndStatusInOrderByIdDesc(chatId, OPEN).map { it.view() }

    @Transactional(readOnly = true)
    fun proposal(chatId: Long, proposalId: Long): ProposalView = find(chatId, proposalId).view()

    fun approve(chatId: Long, proposalId: Long): ApprovedTemplate {
        val (proposal, template) = transaction.execute { approveProposal(chatId, proposalId) }
        val processed = ingestService.reprocessPending(chatId)
        val raw = rawMessageRepository.findById(proposal.rawMessageId).orElse(null)
        return ApprovedTemplate(
            proposal = proposal,
            template = template,
            rawStatus = raw?.parseStatus,
            rawError = raw?.parseError,
            transactionId = transactionRepository.findByRawMessageId(proposal.rawMessageId)?.id,
            otherProcessed = processed.filterKeys { it != proposal.rawMessageId }.count { it.value != LedgerParseStatus.PENDING },
        )
    }

    @Transactional
    fun reject(chatId: Long, proposalId: Long): ProposalView {
        val proposal = findOpen(chatId, proposalId)
        proposal.rejected()
        val raw = rawMessageRepository.findById(proposal.rawMessageId).orElse(null)
        raw?.takeIf { it.parseStatus == LedgerParseStatus.PENDING }?.markIgnored("새 형식 템플릿을 거절함 (초안 #${proposal.id})")
        log.info { "템플릿 초안 #${proposal.id} 거절" }
        return proposal.view(raw)
    }

    private fun awaitsDraft(raw: LedgerRawMessage): Boolean = raw.parseStatus == LedgerParseStatus.PENDING && proposalRepository.findByRawMessageId(raw.id) == null

    private fun draftError(raw: LedgerRawMessage, draft: TemplateDraft): String? = try {
        TemplatePreview.of(draft.toRule(), raw.body, raw.receivedAt)
        null
    } catch (e: BotException) {
        e.message ?: "초안이 맞지 않음"
    }

    private fun saveMismatchedDraft(raw: LedgerRawMessage, error: String): ProposalView {
        log.warn { "템플릿 초안이 원문과 맞지 않음: $error" }
        raw.markFailed("새 형식인데 템플릿 초안이 원문과 맞지 않음: $error")
        return proposalRepository.save(LedgerTemplateProposal.failed(raw.chatId, raw.id, error)).view(raw)
    }

    private fun saveProposal(raw: LedgerRawMessage, draft: TemplateDraft): ProposalView {
        val proposal = proposalRepository.save(
            LedgerTemplateProposal(
                raw.chatId,
                raw.id,
                draft.name.trim().ellipsis(LedgerNotificationTemplate.NAME_LENGTH),
                NotificationTemplate.normalize(draft.pattern),
                TemplateRule.formatMappings(draft.fieldMappings),
                draft.isPayment,
            ),
        )
        log.info { "새 형식 템플릿 초안 #${proposal.id}: ${proposal.name}" }
        return proposal.view(raw)
    }

    private fun approveProposal(chatId: Long, proposalId: Long): Pair<ProposalView, TemplateView> {
        val proposal = findOpen(chatId, proposalId)
        val pattern = proposal.pattern ?: throw ProposalStateException.empty(proposalId)
        val template = templateRepository.findFirstByPattern(pattern)
            ?: templateRepository.save(LedgerNotificationTemplate(proposal.name ?: "새 형식 #${proposal.id}", pattern, proposal.fieldMappings, proposal.isPayment))
        proposal.approved(template.id)
        log.info { "템플릿 초안 #${proposal.id} 승인 → 템플릿 #${template.id} ${template.name}" }
        return proposal.view() to TemplateView.of(template)
    }

    private fun findOpen(chatId: Long, proposalId: Long): LedgerTemplateProposal {
        val proposal = find(chatId, proposalId)
        if (!proposal.open) throw ProposalStateException.alreadyAnswered(proposalId, proposal.status)
        return proposal
    }

    private fun find(chatId: Long, proposalId: Long): LedgerTemplateProposal = proposalRepository.findById(proposalId).orElse(null)?.takeIf { it.chatId == chatId }
        ?: throw LedgerNotFoundException.proposal(proposalId)

    private fun LedgerTemplateProposal.view(raw: LedgerRawMessage? = rawMessageRepository.findById(rawMessageId).orElse(null)): ProposalView = ProposalView.of(this, raw)

    companion object {
        private const val BATCH = 10
        private val OPEN = LedgerTemplateProposalStatus.entries.filter { it.open }
    }
}
