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

/** 초안을 만들 원문 */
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

/** Claude 가 만든 템플릿 초안 */
data class TemplateDraft(
    val name: String,
    val pattern: String,
    val fieldMappings: Map<String, String>,
    val isPayment: Boolean,
) {
    fun toRule(): TemplateRule = TemplateRule.of(0, name, pattern, TemplateRule.formatMappings(fieldMappings), isPayment)
}

/** 템플릿으로 원문을 읽은 결과 (사람에게 보여 줄 것). 결제가 아닌 형식이면 payment=false 만 */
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

        /** 템플릿으로 원문을 읽어 본다. 안 맞거나 결제를 읽지 못하면 BotException (이유) */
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
    /** 초안이 맞지 않은 이유 */
    val error: String?,
    val sender: String?,
    val body: String?,
    /** 이 초안으로 원문을 읽은 결과 */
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
    /** 다시 처리한 뒤 원문 상태 */
    val rawStatus: LedgerParseStatus?,
    val rawError: String?,
    /** 원문으로 만든 결제 (결제가 됐으면) */
    val transactionId: Long?,
    /** 같이 다시 처리돼 템플릿 대기를 벗어난 다른 원문 수 */
    val otherProcessed: Int,
)
