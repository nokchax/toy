package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterType
import com.nokchax.toy.common.ledger.template.ApprovedTemplate
import com.nokchax.toy.common.ledger.template.FilterView
import com.nokchax.toy.common.ledger.template.LedgerFilterService
import com.nokchax.toy.common.ledger.template.LedgerTemplateProposalService
import com.nokchax.toy.common.ledger.template.LedgerTemplateService
import com.nokchax.toy.common.ledger.template.ProposalView
import com.nokchax.toy.common.ledger.template.TemplateView
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component

@Component
class LedgerTemplateTools(
    private val templateService: LedgerTemplateService,
    private val proposalService: LedgerTemplateProposalService,
    private val filterService: LedgerFilterService,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @McpTool(
        name = "ledger_templates",
        description = "알림 템플릿(맞춰 보는 순서대로) · 필터 · 사람의 답을 기다리는 새 형식 초안. 알림 원문은 필터를 모두 통과한 뒤 처음 맞은 템플릿으로 읽는다",
    )
    fun templates(): TemplateOverview = TemplateOverview(
        templates = templateService.templates(),
        filters = filterService.filters(),
        openProposals = proposalService.openProposals(chatId),
    )

    @McpTool(
        name = "ledger_add_template",
        description = "알림 템플릿을 직접 넣는다 (맞춰 보는 순서는 맨 뒤). 문법: 원문을 그대로 쓰고 바뀌는 부분만 {amount} {merchant} {paymentMethod} {installments} {datetime} {currency} {cumulative} {영문이름} 로, " +
            "버릴 부분은 {*} (줄바꿈 포함 아무 글자). 공백 · 줄바꿈은 공백 하나 이상과 맞고, 원문 전체가 맞아야 한다. 사람이 부탁했을 때만 부른다",
    )
    fun addTemplate(
        @McpToolParam(description = "사람이 알아볼 이름 (예: \"하나카드 체크승인 문자\")") name: String,
        @McpToolParam(description = "템플릿 (예: \"{*}하나{card}체크승인 {*} {amount}원{*}{datetime} {merchant}\")") pattern: String,
        @McpToolParam(description = "결제 알림이면 true, 무시할 알림이면 false") isPayment: Boolean,
        @McpToolParam(
            description = "고정값 · 조합, 한 줄에 key=value (key: merchant, paymentMethod, currency, kind, installments, withdrawal, amount, datetime, cumulative). 예: \"paymentMethod=하나카드({card})\\nkind=CANCEL\"",
            required = false,
        ) fieldMappings: String?,
        @McpToolParam(description = "이 템플릿과 맞아야 하는 원문 예시 (안 맞으면 넣지 않는다)", required = false) sample: String?,
    ): TemplateView = templateService.addTemplate(name, pattern, fieldMappings, isPayment, sample)

    @McpTool(name = "ledger_delete_template", description = "알림 템플릿을 지운다. 이미 만든 결제는 그대로. 사람이 부탁했을 때만 부른다")
    fun deleteTemplate(
        @McpToolParam(description = "ledger_templates 의 템플릿 id") id: Long,
    ): TemplateView = templateService.deleteTemplate(id)

    @McpTool(
        name = "ledger_answer_template",
        description = "새 형식 템플릿 초안에 답한다 (봇의 예/아니오 버튼과 같다). 승인하면 템플릿으로 저장하고 기다리던 원문을 다시 처리, 거절하면 원문을 IGNORED 로. 사람이 답을 정했을 때만 부른다",
    )
    fun answerTemplate(
        @McpToolParam(description = "ledger_templates 의 초안 id") proposalId: Long,
        @McpToolParam(description = "true 면 추가, false 면 무시") approve: Boolean,
    ): TemplateAnswer {
        if (approve) return TemplateAnswer.approved(proposalService.approve(chatId, proposalId))
        return TemplateAnswer.rejected(proposalService.reject(chatId, proposalId))
    }

    @McpTool(
        name = "ledger_set_filter",
        description = "템플릿 앞의 보낸 앱 필터를 바꾼다. SENDER: 목록에 있는 앱의 알림만 받는다, SENDER_EXCLUDE: 목록에 있는 앱의 알림은 무시한다. " +
            "보낸 앱이 없는(직접 넣은) 알림은 통과한다. 빈 목록이면 그 필터를 지운다. 사람이 부탁했을 때만 부른다",
    )
    fun setFilter(
        @McpToolParam(description = "SENDER 또는 SENDER_EXCLUDE") type: LedgerNotificationFilterType,
        @McpToolParam(description = "앱 패키지 이름 목록 (예: [\"com.samsung.android.spay\"]). 지금 목록을 바꾸므로 남길 앱도 모두 넣는다") values: List<String>,
    ): FilterView? = filterService.setFilter(type, values)
}

data class TemplateOverview(
    val templates: List<TemplateView>,
    val filters: List<FilterView>,
    val openProposals: List<ProposalView>,
)

data class TemplateAnswer(
    val approved: ApprovedTemplate? = null,
    val rejected: ProposalView? = null,
) {
    companion object {
        fun approved(template: ApprovedTemplate) = TemplateAnswer(approved = template)

        fun rejected(proposal: ProposalView) = TemplateAnswer(rejected = proposal)
    }
}
