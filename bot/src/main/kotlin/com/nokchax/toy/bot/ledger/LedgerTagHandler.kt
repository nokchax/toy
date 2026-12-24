package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.calendar.CalendarArgs
import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandHandler
import com.nokchax.toy.bot.command.SubCommand
import com.nokchax.toy.bot.command.SubCommandsOf
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.today
import com.nokchax.toy.common.ledger.tag.LedgerTagService
import org.springframework.stereotype.Component
import java.time.Clock

@Component
@SubCommandsOf("ledger")
class LedgerTagHandler(
    private val tagService: LedgerTagService,
    private val clock: Clock,
) : CommandHandler {

    @SubCommand("tag", aliases = ["t"], usage = "/ledger tag [이름 [기간]|add|rm|del]", description = "태그 (여행처럼 결제 묶어 보기)")
    fun tag(request: BotRequest): TextResponse = when (request.arg(0)?.lowercase()) {
        null, "list", "ls" -> TextResponse(LedgerTagFormats.list(tagService.list(request.chatId)))
        "add", "a" -> attachTag(request)
        "rm", "remove" -> detachTag(request)
        "del", "delete" -> deleteTag(request)
        else -> if (request.arg(1) == null) tagReport(request) else setTagPeriod(request)
    }

    private fun attachTag(request: BotRequest): TextResponse {
        val tag = tagService.attach(request.chatId, request.longArg(1, TAG_PAYMENT_USAGE), request.arg(2, TAG_PAYMENT_USAGE))
        return TextResponse(LedgerTagFormats.changed(tag, if (tag.added > 0) "붙였다옹" else "이미 붙어 있다옹"))
    }

    private fun detachTag(request: BotRequest): TextResponse {
        val tag = tagService.detach(request.chatId, request.longArg(1, TAG_PAYMENT_USAGE), request.arg(2, TAG_PAYMENT_USAGE))
        return TextResponse(LedgerTagFormats.changed(tag, "뗐다옹"))
    }

    private fun deleteTag(request: BotRequest): TextResponse {
        val name = request.arg(1, "/ledger tag del <태그>")
        val detached = tagService.delete(request.chatId, name)
        return TextResponse("🔖 $name 태그를 지웠다옹 (결제 ${detached}건은 그대로, 태그만 뗌)")
    }

    private fun tagReport(request: BotRequest) = TextResponse(LedgerTagFormats.report(tagService.report(request.chatId, request.arg(0, TAG_PERIOD_USAGE))))

    private fun setTagPeriod(request: BotRequest): TextResponse {
        val period = request.rest(1, TAG_PERIOD_USAGE).replace(" ", "")
        val (from, to) = CalendarArgs.dates(period, clock.today(), future = false) ?: botError(TAG_PERIOD_USAGE)
        val tag = tagService.create(request.chatId, request.arg(0, TAG_PERIOD_USAGE), from, to)
        return TextResponse(LedgerTagFormats.changed(tag, "기간을 정했다옹. 이미 있던 결제 ${tag.added}건에 붙였고, 새로 들어오는 결제에도 붙인다옹"))
    }

    companion object {
        private const val TAG_PAYMENT_USAGE = "/ledger tag add <결제 id> <태그>\n/ledger tag rm <결제 id> <태그>"
        private const val TAG_PERIOD_USAGE = "/ledger tag <태그> <기간> (예: 12/5~12/7, 2026-12-05, 오늘)"
    }
}
