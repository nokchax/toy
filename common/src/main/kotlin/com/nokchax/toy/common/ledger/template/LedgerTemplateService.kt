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
import java.time.ZonedDateTime

/**
 * 알림 템플릿 관리와 새 형식 초안(제안)의 흐름. 필터 관리는 LedgerFilterService.
 * 맞는 템플릿이 없는 원문 → (bot) Claude 초안 → 원문과 맞는지 확인해 저장 → (bot) 사람에게 묻기 → 승인하면 템플릿 저장 후 다시 처리, 거절하면 IGNORED.
 * 초안 만들기(LLM)와 보내기는 bot 이 하고, 여기는 DB 만 쓴다.
 */
@Service
class LedgerTemplateService(
    private val templateRepository: LedgerNotificationTemplateRepository,
    private val proposalRepository: LedgerTemplateProposalRepository,
    private val rawMessageRepository: LedgerRawMessageRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val ingestService: LedgerIngestService,
    transactionManager: PlatformTransactionManager,
) {
    private val log = KotlinLogging.logger {}
    private val transaction = TransactionTemplate(transactionManager)

    @Transactional(readOnly = true)
    fun templates(): List<TemplateView> = templateRepository.findAllByOrderById().map(TemplateView::of)

    /** 템플릿을 직접 넣는다 (MCP). sample 을 주면 그 원문과 맞는지 확인한다. 맞춰 볼 순서는 맨 뒤 */
    @Transactional
    fun addTemplate(name: String, pattern: String, fieldMappings: String?, isPayment: Boolean, sample: String?): TemplateView {
        val rule = TemplateRule.of(0, name, pattern, fieldMappings, isPayment)
        sample?.let { TemplatePreview.of(rule, it, ZonedDateTime.now()) }
        templateRepository.findFirstByPattern(rule.template.pattern)?.let { throw InvalidTemplateException.duplicate(it.id, it.name) }
        val saved = templateRepository.save(LedgerNotificationTemplate(name.trim().ellipsis(LedgerNotificationTemplate.NAME_LENGTH), rule.template.pattern, TemplateRule.formatMappings(rule.mappings), isPayment))
        log.info { "알림 템플릿 추가: #${saved.id} ${saved.name}" }
        return TemplateView.of(saved)
    }

    /** 템플릿을 지운다. 이미 만든 결제는 그대로 */
    @Transactional
    fun deleteTemplate(id: Long): TemplateView {
        val template = templateRepository.findById(id).orElse(null) ?: throw LedgerNotFoundException.template(id)
        templateRepository.delete(template)
        log.info { "알림 템플릿 삭제: #$id ${template.name}" }
        return TemplateView.of(template)
    }

    /** 초안을 만들 원문 (템플릿이 없어 PENDING 인데 초안이 아직 없는 것) */
    @Transactional(readOnly = true)
    fun draftTargets(limit: Int = BATCH): List<DraftTarget> = rawMessageRepository.findDraftTargets(Limit.of(limit)).map(DraftTarget::of)

    /**
     * Claude 가 만든 초안을 저장한다. 원문과 맞지 않거나 결제를 읽지 못하면 FAILED 로 남기고 원문도 FAILED (사람에게 묻지 않는다).
     * 그 사이 원문이 처리됐으면(다른 초안 승인 등) 저장하지 않고 null
     */
    @Transactional
    fun saveDraft(rawMessageId: Long, draft: TemplateDraft): ProposalView? = withLogFields(LogFields.RAW_MESSAGE_ID to rawMessageId) {
        val raw = rawMessageRepository.findById(rawMessageId).orElseThrow()
        if (!awaitsDraft(raw)) return@withLogFields null
        draftError(raw, draft)?.let { return@withLogFields saveMismatchedDraft(raw, it) }
        saveProposal(raw, draft)
    }

    /** 초안을 만들지 못함 (Claude 가 거절 등). 원문은 FAILED */
    @Transactional
    fun failDraft(rawMessageId: Long, reason: String): ProposalView? {
        val raw = rawMessageRepository.findById(rawMessageId).orElseThrow()
        if (!awaitsDraft(raw)) return null
        raw.markFailed("새 형식인데 템플릿 초안을 만들지 못함: $reason")
        return proposalRepository.save(LedgerTemplateProposal.failed(raw.chatId, raw.id, reason)).view(raw)
    }

    /** 보낼 초안 (만들었는데 아직 묻지 않은 것) */
    @Transactional(readOnly = true)
    fun toAsk(): List<ProposalView> = proposalRepository.findTop10ByStatusOrderById(LedgerTemplateProposalStatus.DRAFTED).map { it.view() }

    @Transactional
    fun markAsked(proposalId: Long, messageId: Int) {
        proposalRepository.findById(proposalId).orElseThrow().takeIf { it.status == LedgerTemplateProposalStatus.DRAFTED }?.asked(messageId)
    }

    /** 답을 기다리는 초안 (최근 것부터) */
    @Transactional(readOnly = true)
    fun openProposals(chatId: Long): List<ProposalView> = proposalRepository.findTop20ByChatIdAndStatusInOrderByIdDesc(chatId, OPEN).map { it.view() }

    @Transactional(readOnly = true)
    fun proposal(chatId: Long, proposalId: Long): ProposalView = find(chatId, proposalId).view()

    /**
     * 승인: 템플릿으로 저장하고(같은 형식이 있으면 그것을 쓴다), 템플릿을 기다리던 원문을 모두 다시 처리한다.
     * 이미 답한 초안이면 BotException
     */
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

    /** 거절: 원문은 결제가 아닌 것(IGNORED)으로. 다시 처리해도 다시 묻지 않는다 */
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
