package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.BotCommand
import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandHandler
import com.nokchax.toy.bot.command.SubCommand
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.function.today
import com.nokchax.toy.common.ledger.query.LedgerQueryService
import com.nokchax.toy.common.ledger.question.LedgerQuestionQueryService
import com.nokchax.toy.common.ledger.summary.LedgerSummaryService
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

@Component
@BotCommand("ledger", aliases = ["lg"], description = "가계부")
class LedgerHandler(
    private val questionQueryService: LedgerQuestionQueryService,
    private val queryService: LedgerQueryService,
    private val summaryService: LedgerSummaryService,
    private val clock: Clock,
) : CommandHandler {

    @SubCommand("", usage = "/ledger", description = "오늘 · 이번 달 합계와 답을 기다리는 결제")
    fun open(request: BotRequest): TextResponse {
        val headline = LedgerSummaryFormats.headline(summaryService.overview(request.chatId, clock.now()))
        return TextResponse("$headline\n\n${LedgerListFormats.openList(questionQueryService.openQuestions(request.chatId))}")
    }

    @SubCommand("sum", aliases = ["s", "summary"], usage = "/ledger sum", description = "오늘 · 이번 주 · 이번 달, 지난달 대비, 분류별 비중")
    fun summary(request: BotRequest) = TextResponse(LedgerSummaryFormats.overview(summaryService.overview(request.chatId, clock.now())))

    @SubCommand("month", aliases = ["m"], usage = MONTH_USAGE, description = "한 달 결산 (없으면 이번 달)")
    fun month(request: BotRequest): TextResponse {
        val today = clock.today()
        val month = parseMonth(request.arg(0), YearMonth.from(today)) ?: botError(MONTH_USAGE)
        return TextResponse(LedgerSummaryFormats.monthReport(summaryService.monthReport(request.chatId, month, today)))
    }

    @SubCommand("list", aliases = ["ls", "l"], usage = LIST_USAGE, description = "이번 달 결제 (일수를 주면 최근 며칠)")
    fun list(request: BotRequest): TextResponse {
        val days = request.arg(0)?.let { daysFrom(it) }
        val today = clock.now().truncatedTo(ChronoUnit.DAYS)
        if (days == null) return paidSince(request.chatId, today.withDayOfMonth(1), "${today.monthValue}월")
        return paidSince(request.chatId, today.minusDays(days), "최근 ${days}일")
    }

    private fun daysFrom(text: String): Long = text.toLongOrNull()?.takeIf { it >= 0 } ?: botError(LIST_USAGE)

    private fun paidSince(chatId: Long, since: ZonedDateTime, title: String) = TextResponse(LedgerListFormats.transactions(title, queryService.transactions(chatId, since)))

    companion object {
        private const val MONTH_USAGE = "/ledger month [last|2026-11|11]"
        private const val LIST_USAGE = "/ledger list [일수]"

        /** 글로 준 달. 1~12 는 지난 열두 달 가운데 그 달이다. 달이 아니면 null */
        fun parseMonth(arg: String?, current: YearMonth): YearMonth? = when (arg?.lowercase()) {
            null, "this", "이번달" -> current
            "last", "prev", "지난달" -> current.minusMonths(1)
            else -> runCatching { YearMonth.parse(arg) }.getOrNull() ?: arg.toIntOrNull()?.let { latest(it, current) }
        }

        private fun latest(month: Int, current: YearMonth): YearMonth? {
            if (month !in 1..12) return null
            val thisYear = current.withMonth(month)
            return if (thisYear.isAfter(current)) thisYear.minusYears(1) else thisYear
        }
    }
}
