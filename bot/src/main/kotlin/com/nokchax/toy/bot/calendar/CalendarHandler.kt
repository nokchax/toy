package com.nokchax.toy.bot.calendar

import com.nokchax.toy.bot.command.BotCommand
import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandHandler
import com.nokchax.toy.bot.command.SubCommand
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.common.calendar.CalendarEventView
import com.nokchax.toy.common.calendar.CalendarService
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.today
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate

@Component
@BotCommand("calendar", aliases = ["cal"], description = "구글 캘린더 일정")
class CalendarHandler(
    private val calendarService: CalendarService,
    private val clock: Clock,
) : CommandHandler {

    @SubCommand("", usage = "/cal [날짜|날짜~날짜]", description = "일정 (없으면 오늘부터 7일). 날짜: 오늘 · 내일 · 12/24 · 2026-12-24")
    fun list(request: BotRequest): TextResponse {
        val today = clock.today()
        val (from, to) = request.arg(0)?.let { CalendarArgs.dates(it, today, future = false) ?: botError(LIST_USAGE) } ?: (today to today.plusDays(LIST_DAYS - 1))
        val events = calendarService.list(from.toString(), to.toString(), null)
        return listed(from, to, events)
    }

    @SubCommand("find", aliases = ["f", "search"], usage = FIND_USAGE, description = "오늘부터 92일 일정에서 찾기 (제목 · 장소 · 메모)")
    fun find(request: BotRequest): TextResponse {
        val query = request.rest(0, FIND_USAGE)
        val today = clock.today()
        val to = today.plusDays(FIND_DAYS - 1)
        val events = calendarService.list(today.toString(), to.toString(), query)
        return listed(today, to, events, query)
    }

    @SubCommand(
        "add",
        aliases = ["a"],
        usage = "/cal add <날짜[~날짜]> [시각[-시각]] <제목>",
        description = "일정 등록. 시각이 없으면 하루 종일, 끝 시각이 없으면 1시간 (예: /cal add 내일 15:00 치과)",
    )
    fun add(request: BotRequest): TextResponse {
        val time = CalendarArgs.whenOf(request.args, clock.today(), ADD_USAGE)
        val event = calendarService.add(request.rest(time.used, ADD_USAGE), time.start, time.end, null, null)
        return saved("등록했다옹", event)
    }

    @SubCommand(
        "mv",
        aliases = ["move"],
        usage = "/cal mv <id> <날짜[~날짜]> [시각[-시각]]",
        description = "일정 옮기기. 시각을 안 주면 원래 시각, 끝을 안 주면 원래 길이",
    )
    fun move(request: BotRequest): TextResponse {
        val id = calendarService.resolve(request.arg(0, MOVE_USAGE))
        val requested = CalendarArgs.whenOf(request.args.drop(1), clock.today(), MOVE_USAGE)
        val time = keepingTime(requested, calendarService.get(id))
        val moved = calendarService.update(id, null, time.start, time.end, null, null)
        return saved("옮겼다옹", moved)
    }

    @SubCommand("rename", aliases = ["title"], usage = RENAME_USAGE, description = "일정 제목 바꾸기")
    fun rename(request: BotRequest): TextResponse {
        val id = calendarService.resolve(request.arg(0, RENAME_USAGE))
        val renamed = calendarService.update(id, request.rest(1, RENAME_USAGE), null, null, null, null)
        return saved("바꿨다옹", renamed)
    }

    @SubCommand("del", aliases = ["delete", "rm"], usage = DELETE_USAGE, description = "일정 지우기 (바로 지운다)")
    fun delete(request: BotRequest): TextResponse {
        val deleted = calendarService.delete(calendarService.resolve(request.arg(0, DELETE_USAGE)))
        return TextResponse(CalendarFormats.deleted(deleted))
    }

    /** 날짜 하나만 주고 옮기면 원래 시각과 길이를 그대로 둔다 */
    private fun keepingTime(requested: CalendarArgs.When, existing: CalendarEventView): CalendarArgs.When {
        val keepsTime = !requested.timed && !existing.allDay && requested.end == requested.start
        if (!keepsTime) return requested
        return requested.copy(start = "${requested.start}T${existing.start.substringAfter(' ')}", end = null)
    }

    private fun listed(from: LocalDate, to: LocalDate, events: List<CalendarEventView>, query: String? = null) = TextResponse(CalendarFormats.list(from, to, events, query), CalendarFormats.listButtons(events))

    private fun saved(done: String, event: CalendarEventView) = TextResponse("✅ $done\n${CalendarFormats.one(event)}", CalendarFormats.eventButtons(event))

    companion object {
        private const val LIST_DAYS = 7L
        private const val FIND_DAYS = 92L
        private const val LIST_USAGE = "/cal [날짜|날짜~날짜] (날짜: 오늘 · 내일 · 12/24 · 2026-12-24)"
        private const val ADD_USAGE = "/cal add <날짜[~날짜]> [시각[-시각]] <제목> (예: /cal add 내일 15:00 치과, /cal add 12/24~12/26 제주 여행)"
        private const val MOVE_USAGE = "/cal mv <id> <날짜[~날짜]> [시각[-시각]] (예: /cal mv 6p6l5s 12/3 16:00)"
        private const val FIND_USAGE = "/cal find <검색어>"
        private const val RENAME_USAGE = "/cal rename <id> <제목>"
        private const val DELETE_USAGE = "/cal del <id>"
    }
}
