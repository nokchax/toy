package com.nokchax.toy.common.ledger

import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilter
import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterRepository
import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterType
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
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.data.domain.Limit
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.time.ZonedDateTime

@Service
class LedgerTemplateService(
    private val templateRepository: LedgerNotificationTemplateRepository,
    private val filterRepository: LedgerNotificationFilterRepository,
    private val proposalRepository: LedgerTemplateProposalRepository,
    private val rawMessageRepository: LedgerRawMessageRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val ingestService: LedgerIngestService,
    transactionManager: PlatformTransactionManager,
) {
    private val log = KotlinLogging.logger {}
    private val transaction = TransactionTemplate(transactionManager)

    @Transactional(readOnly = true)
    fun templates(): List<TemplateView> = templateRepository.findAllByOrderById().map { it.view() }

    @Transactional
    fun addTemplate(name: String, pattern: String, fieldMappings: String?, isPayment: Boolean, sample: String?): TemplateView {
        val rule = TemplateRule.of(0, name, pattern, fieldMappings, isPayment)
        sample?.let { preview(rule, it, ZonedDateTime.now()) }
        templateRepository.findFirstByPattern(rule.template.pattern)?.let { botError("같은 형식의 템플릿이 이미 있다옹 (#${it.id} ${it.name})") }
        val saved = templateRepository.save(LedgerNotificationTemplate(name.trim().ellipsis(LedgerNotificationTemplate.NAME_LENGTH), rule.template.pattern, TemplateRule.formatMappings(rule.mappings), isPayment))
        log.info { "알림 템플릿 추가: #${saved.id} ${saved.name}" }
        return saved.view()
    }

    @Transactional
    fun deleteTemplate(id: Long): TemplateView {
        val template = templateRepository.findById(id).orElse(null) ?: botError("없는 템플릿이다옹: #$id")
        templateRepository.delete(template)
        log.info { "알림 템플릿 삭제: #$id ${template.name}" }
        return template.view()
    }

    @Transactional(readOnly = true)
    fun filters(): List<FilterView> = filterRepository.findAllByOrderById().map { it.view() }

    @Transactional
    fun setFilter(type: LedgerNotificationFilterType, values: List<String>): FilterView? {
        val cleaned = values.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val filter = filterRepository.findFirstByType(type)
        if (cleaned.isEmpty()) {
            filter?.let { filterRepository.delete(it) }
            return null
        }
        if (cleaned.joinToString("\n").length > LedgerNotificationFilter.VALUES_LENGTH) botError("필터 값이 너무 많다옹")
        val saved = filter?.apply { change(cleaned) } ?: filterRepository.save(LedgerNotificationFilter(type, cleaned.joinToString("\n")))
        return saved.view()
    }

    @Transactional(readOnly = true)
    fun draftTargets(limit: Int = BATCH): List<DraftTarget> = rawMessageRepository.findDraftTargets(Limit.of(limit)).map { DraftTarget(it.id, it.chatId, it.sender, it.body) }

    @Transactional
    fun saveDraft(rawMessageId: Long, draft: TemplateDraft): ProposalView? = withLogFields(LogFields.RAW_MESSAGE_ID to rawMessageId) {
        val raw = rawMessageRepository.findById(rawMessageId).orElseThrow()
        if (raw.parseStatus != LedgerParseStatus.PENDING || proposalRepository.findByRawMessageId(raw.id) != null) return@withLogFields null

        val error = try {
            preview(TemplateRule.of(0, draft.name, draft.pattern, TemplateRule.formatMappings(draft.fieldMappings), draft.isPayment), raw.body, raw.receivedAt)
            null
        } catch (e: BotException) {
            e.message ?: "초안이 맞지 않음"
        }
        if (error != null) {
            log.warn { "템플릿 초안이 원문과 맞지 않음: $error" }
            raw.markFailed("새 형식인데 템플릿 초안이 원문과 맞지 않음: $error")
            return@withLogFields proposalRepository.save(LedgerTemplateProposal.failed(raw.chatId, raw.id, error)).view(raw)
        }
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
        proposal.view(raw)
    }

    @Transactional
    fun failDraft(rawMessageId: Long, reason: String): ProposalView? {
        val raw = rawMessageRepository.findById(rawMessageId).orElseThrow()
        if (raw.parseStatus != LedgerParseStatus.PENDING || proposalRepository.findByRawMessageId(raw.id) != null) return null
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
        val (proposalView, template) = transaction.execute {
            val proposal = find(chatId, proposalId)
            if (!proposal.open) botError("이미 답한 템플릿 초안이다옹 (#$proposalId: ${proposal.status.label()})")
            val pattern = proposal.pattern ?: botError("내용이 없는 초안이다옹: #$proposalId")
            val template = templateRepository.findFirstByPattern(pattern)
                ?: templateRepository.save(LedgerNotificationTemplate(proposal.name ?: "새 형식 #${proposal.id}", pattern, proposal.fieldMappings, proposal.isPayment))
            proposal.approved(template.id)
            log.info { "템플릿 초안 #${proposal.id} 승인 → 템플릿 #${template.id} ${template.name}" }
            proposal.view() to template.view()
        }
        val processed = ingestService.reprocessPending(chatId)
        val raw = rawMessageRepository.findById(proposalView.rawMessageId).orElse(null)
        return ApprovedTemplate(
            proposal = proposalView,
            template = template,
            rawStatus = raw?.parseStatus,
            rawError = raw?.parseError,
            transactionId = transactionRepository.findByRawMessageId(proposalView.rawMessageId)?.id,
            otherProcessed = processed.filterKeys { it != proposalView.rawMessageId }.count { it.value != LedgerParseStatus.PENDING },
        )
    }

    @Transactional
    fun reject(chatId: Long, proposalId: Long): ProposalView {
        val proposal = find(chatId, proposalId)
        if (!proposal.open) botError("이미 답한 템플릿 초안이다옹 (#$proposalId: ${proposal.status.label()})")
        proposal.rejected()
        val raw = rawMessageRepository.findById(proposal.rawMessageId).orElse(null)
        raw?.takeIf { it.parseStatus == LedgerParseStatus.PENDING }?.markIgnored("새 형식 템플릿을 거절함 (초안 #${proposal.id})")
        log.info { "템플릿 초안 #${proposal.id} 거절" }
        return proposal.view(raw)
    }

    private fun find(chatId: Long, proposalId: Long): LedgerTemplateProposal = proposalRepository.findById(proposalId).orElse(null)?.takeIf { it.chatId == chatId }
        ?: botError("없는 템플릿 초안이다옹: #$proposalId")

    private fun LedgerTemplateProposal.view(raw: LedgerRawMessage? = rawMessageRepository.findById(rawMessageId).orElse(null)): ProposalView {
        val text = pattern
        val preview = if (status == LedgerTemplateProposalStatus.FAILED || text == null || raw == null) {
            null
        } else {
            try {
                preview(TemplateRule.of(0, name ?: "", text, fieldMappings, isPayment), raw.body, raw.receivedAt)
            } catch (_: BotException) {
                null
            }
        }
        return ProposalView(id, chatId, rawMessageId, status, name, pattern, fieldMappings, isPayment, error, raw?.sender, raw?.body, preview)
    }

    private fun LedgerTemplateProposalStatus.label() = when (this) {
        LedgerTemplateProposalStatus.APPROVED -> "승인함"
        LedgerTemplateProposalStatus.REJECTED -> "거절함"
        LedgerTemplateProposalStatus.CLOSED -> "다른 템플릿으로 처리됨"
        LedgerTemplateProposalStatus.FAILED -> "초안이 맞지 않음"
        else -> name
    }

    companion object {
        private const val BATCH = 10
        private val OPEN = listOf(LedgerTemplateProposalStatus.DRAFTED, LedgerTemplateProposalStatus.ASKED)

        fun preview(rule: TemplateRule, body: String, receivedAt: ZonedDateTime): TemplatePreview {
            val values = rule.template.match(body) ?: botError("템플릿이 원문과 맞지 않는다옹")
            if (!rule.isPayment) return TemplatePreview(payment = false)
            return when (val result = NotificationParser.read(rule, values, NotificationTemplate.normalize(body), receivedAt)) {
                is ParseResult.Payment -> TemplatePreview(
                    payment = true,
                    kind = result.kind,
                    amount = result.amount,
                    currency = result.currency,
                    merchant = result.merchant,
                    paymentMethod = result.paymentMethod,
                    installmentMonths = result.installmentMonths,
                    paidAt = result.paidAt,
                    withdrawal = result.withdrawal,
                )

                is ParseResult.Failure -> botError(result.reason)

                else -> botError("결제를 읽지 못했다옹")
            }
        }
    }
}

fun LedgerNotificationTemplate.toRule(): TemplateRule = TemplateRule.of(id, name, pattern, fieldMappings, isPayment)

private fun LedgerNotificationTemplate.view() = TemplateView(id, name, pattern, fieldMappings, isPayment)

private fun LedgerNotificationFilter.view() = FilterView(id, type, values)

data class TemplateView(
    val id: Long,
    val name: String,
    val pattern: String,
    val fieldMappings: String?,
    val isPayment: Boolean,
)

data class FilterView(
    val id: Long,
    val type: LedgerNotificationFilterType,
    val values: List<String>,
)

data class DraftTarget(
    val rawMessageId: Long,
    val chatId: Long,
    val sender: String?,
    val body: String,
)

data class TemplateDraft(
    val name: String,
    val pattern: String,
    val fieldMappings: Map<String, String>,
    val isPayment: Boolean,
)

data class TemplatePreview(
    val payment: Boolean,
    val kind: PaymentKind? = null,
    val amount: BigDecimal? = null,
    val currency: String? = null,
    val merchant: String? = null,
    val paymentMethod: String? = null,
    val installmentMonths: Int? = null,
    val paidAt: ZonedDateTime? = null,
    val withdrawal: Boolean = false,
)

data class ProposalView(
    val id: Long,
    val chatId: Long,
    val rawMessageId: Long,
    val status: LedgerTemplateProposalStatus,
    val name: String?,
    val pattern: String?,
    val fieldMappings: String?,
    val isPayment: Boolean,
    val error: String?,
    val sender: String?,
    val body: String?,
    val preview: TemplatePreview?,
)

data class ApprovedTemplate(
    val proposal: ProposalView,
    val template: TemplateView,
    val rawStatus: LedgerParseStatus?,
    val rawError: String?,
    val transactionId: Long?,
    val otherProcessed: Int,
)
