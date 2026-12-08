package com.nokchax.toy.common.ledger.template

import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilter
import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterType
import com.nokchax.toy.common.domain.ledger.LedgerNotificationTemplate
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposal
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposalStatus
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.ledger.parse.ParseResult
import com.nokchax.toy.common.ledger.parse.PaymentKind
import com.nokchax.toy.common.ledger.parse.TemplateRule
import java.math.BigDecimal
import java.time.ZonedDateTime

data class TemplateView(
    val id: Long,
    val name: String,
    val pattern: String,
    val fieldMappings: String?,
    val isPayment: Boolean,
) {
    companion object {
        fun of(template: LedgerNotificationTemplate) = TemplateView(template.id, template.name, template.pattern, template.fieldMappings, template.isPayment)
    }
}

data class FilterView(
    val id: Long,
    val type: LedgerNotificationFilterType,
    val values: List<String>,
) {
    companion object {
        fun of(filter: LedgerNotificationFilter) = FilterView(filter.id, filter.type, filter.values)
    }
}

data class DraftTarget(
    val rawMessageId: Long,
    val chatId: Long,
    val sender: String?,
    val body: String,
) {
    companion object {
        fun of(raw: LedgerRawMessage) = DraftTarget(raw.id, raw.chatId, raw.sender, raw.body)
    }
}

data class TemplateDraft(
    val name: String,
    val pattern: String,
    val fieldMappings: Map<String, String>,
    val isPayment: Boolean,
) {
    fun toRule(): TemplateRule = TemplateRule.of(0, name, pattern, TemplateRule.formatMappings(fieldMappings), isPayment)
}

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
) {
    companion object {
        private val NOT_PAYMENT = TemplatePreview(payment = false)

        fun of(rule: TemplateRule, body: String, receivedAt: ZonedDateTime): TemplatePreview = rule.readSample(body, receivedAt)?.let(::of) ?: NOT_PAYMENT

        private fun of(payment: ParseResult.Payment) = TemplatePreview(
            payment = true,
            kind = payment.kind,
            amount = payment.amount,
            currency = payment.currency,
            merchant = payment.merchant,
            paymentMethod = payment.paymentMethod,
            installmentMonths = payment.installmentMonths,
            paidAt = payment.paidAt,
            withdrawal = payment.withdrawal,
        )
    }
}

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
) {
    companion object {
        fun of(proposal: LedgerTemplateProposal, raw: LedgerRawMessage?) = with(proposal) {
            ProposalView(id, chatId, rawMessageId, status, name, pattern, fieldMappings, isPayment, error, raw?.sender, raw?.body, preview(proposal, raw))
        }

        private fun preview(proposal: LedgerTemplateProposal, raw: LedgerRawMessage?): TemplatePreview? {
            val pattern = proposal.pattern ?: return null
            if (proposal.status == LedgerTemplateProposalStatus.FAILED || raw == null) return null
            return try {
                TemplatePreview.of(TemplateRule.of(0, proposal.name ?: "", pattern, proposal.fieldMappings, proposal.isPayment), raw.body, raw.receivedAt)
            } catch (_: BotException) {
                null
            }
        }
    }
}

data class ApprovedTemplate(
    val proposal: ProposalView,
    val template: TemplateView,
    val rawStatus: LedgerParseStatus?,
    val rawError: String?,
    val transactionId: Long?,
    val otherProcessed: Int,
)
