package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandHandler
import com.nokchax.toy.bot.command.SubCommand
import com.nokchax.toy.bot.command.SubCommandsOf
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.bot.command.enumArg
import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterType
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.ledger.template.LedgerFilterService
import com.nokchax.toy.common.ledger.template.LedgerTemplateProposalService
import com.nokchax.toy.common.ledger.template.LedgerTemplateService
import org.springframework.stereotype.Component

@Component
@SubCommandsOf("ledger")
class LedgerTemplateHandler(
    private val templateService: LedgerTemplateService,
    private val proposalService: LedgerTemplateProposalService,
    private val filterService: LedgerFilterService,
) : CommandHandler {

    @SubCommand("tpl", aliases = ["template"], usage = TPL_USAGE, description = "알림 템플릿 목록 · 지우기")
    fun templates(request: BotRequest): TextResponse = when (request.arg(0)?.lowercase()) {
        null, "list", "ls" -> TextResponse(LedgerTemplateFormats.list(templateService.templates(), filterService.filters(), proposalService.openProposals(request.chatId)))
        "del", "rm" -> deleteTemplate(request)
        else -> botError(TPL_USAGE)
    }

    @SubCommand("tplok", usage = TPL_OK_USAGE, description = "새 알림 형식 템플릿 추가 (버튼)")
    fun approveTemplate(request: BotRequest) = TextResponse(LedgerTemplateFormats.approved(proposalService.approve(request.chatId, request.longArg(0, TPL_OK_USAGE))))

    @SubCommand("tplno", usage = TPL_NO_USAGE, description = "새 알림 형식 무시 (버튼)")
    fun rejectTemplate(request: BotRequest) = TextResponse(LedgerTemplateFormats.rejected(proposalService.reject(request.chatId, request.longArg(0, TPL_NO_USAGE))))

    @SubCommand("filter", usage = FILTER_USAGE, description = "알림 필터 (받는 앱 · 거르는 앱)")
    fun filter(request: BotRequest): TextResponse {
        val type = request.enumArg<LedgerNotificationFilterType>(0, FILTER_USAGE) ?: return TextResponse(LedgerTemplateFormats.filters(filterService.filters()))
        val values = request.arg(1)?.let { request.rest(1, FILTER_USAGE).split(',', ' ').filter { it.isNotBlank() } } ?: emptyList()
        return TextResponse(LedgerTemplateFormats.filter(type.name, filterService.setFilter(type, values)))
    }

    private fun deleteTemplate(request: BotRequest): TextResponse {
        val template = templateService.deleteTemplate(request.longArg(1, TPL_USAGE))
        return TextResponse("🧩 템플릿 #${template.id} ${template.name} 를 지웠다옹 (만든 결제는 그대로)")
    }

    companion object {
        private const val TPL_USAGE = "/ledger tpl [del <템플릿 id>]"
        private const val TPL_OK_USAGE = "/ledger tplok <초안 id>"
        private const val TPL_NO_USAGE = "/ledger tplno <초안 id>"
        private const val FILTER_USAGE = "/ledger filter [SENDER|SENDER_EXCLUDE [앱,앱...]] (앱을 비우면 그 필터를 지운다)"
    }
}
