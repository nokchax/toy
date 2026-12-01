package com.nokchax.toy.bot.calendar

import com.nokchax.toy.bot.command.BotCommand
import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandHandler
import com.nokchax.toy.bot.command.SubCommand
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.common.calendar.CalendarService
import com.nokchax.toy.common.exception.botError
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate

/**
 * 구글 캘린더 명령 (internal MCP calendar_* 와 짝). 말로 하는 등록 · 수정은 claude-agent 가 MCP 로 한다.
 * 날짜 · 시각 글은 CalendarArgs 참고. 일정은 목록에 보이는 id 앞글자([6p6l5s])로 가리킨다.
 */
@Component
@BotCommand("calendar", aliases = ["cal"], description = "구글 캘린더 일정")
class CalendarHandler(
    private val calendarService: CalendarService,
    private val clock: Clock,
) : CommandHandler {

    @SubCommand("", usage = "/cal [날짜|날짜~날짜]", description = "일정 (없으면 오늘부터 7일). 날짜: 오늘 · 내일 · 12/24 · 2026-12-24")
    fun list(request: BotRequest): TextResponse {
        val today = today()
        val (from, to) = request.arg(0)?.let { CalendarArgs.dates(it, today, future = false) ?: botError(LIST_USAGE) } ?: (today to today.plusDays(6))
        val events = calendarService.list(from.toString(), to.toString(), null)
        return TextResponse(CalendarFormats.list(from, to, events), CalendarFormats.listButtons(events))
    }

    @SubCommand("find", aliases = ["f", "search"], usage = "/cal find <검색어>", description = "오늘부터 92일 일정에서 찾기 (제목 · 장소 · 메모)")
    fun find(request: BotRequest): TextResponse {
        val query = request.rest(0, "/cal find <검색어>")
        val today = today()
        val to = today.plusDays(91)
        val events = calendarService.list(today.toString(), to.toString(), query)
        return TextResponse(CalendarFormats.list(today, to, events, query), CalendarFormats.listButtons(events))
    }

    @SubCommand(
        "add",
        aliases = ["a"],
        usage = "/cal add <날짜[~날짜]> [시각[-시각]] <제목>",
        description = "일정 등록. 시각이 없으면 하루 종일, 끝 시각이 없으면 1시간 (예: /cal add 내일 15:00 치과)",
    )
    fun add(request: BotRequest): TextResponse {
        val (time, used) = CalendarArgs.whenOf(request.args, today(), ADD_USAGE)
        val event = calendarService.add(request.rest(used, ADD_USAGE), time.start, time.end, null, null)
        return TextResponse("✅ 등록했다옹\n${CalendarFormats.one(event)}", CalendarFormats.eventButtons(event))
    }

    @SubCommand(
        "mv",
        aliases = ["move"],
        usage = "/cal mv <id> <날짜[~날짜]> [시각[-시각]]",
        description = "일정 옮기기. 시각을 안 주면 원래 시각, 끝을 안 주면 원래 길이",
    )
    fun move(request: BotRequest): TextResponse {
        val id = calendarService.resolve(request.arg(0, MOVE_USAGE))
        val (time, _) = CalendarArgs.whenOf(request.args.drop(1), today(), MOVE_USAGE)
        val existing = calendarService.get(id)
        // 날짜만 바꾸면 원래 시각을 그대로 쓴다 (하루 종일로 바뀌지 않게)
        val keepTime = !time.timed && !existing.allDay && time.end == time.start
        val start = if (keepTime) "${time.start}T${existing.start.substringAfter(' ')}" else time.start
        val end = if (keepTime) null else time.end
        val moved = calendarService.update(id, null, start, end, null, null)
        return TextResponse("✅ 옮겼다옹\n${CalendarFormats.one(moved)}", CalendarFormats.eventButtons(moved))
    }

    @SubCommand("rename", aliases = ["title"], usage = "/cal rename <id> <제목>", description = "일정 제목 바꾸기")
    fun rename(request: BotRequest): TextResponse {
        val usage = "/cal rename <id> <제목>"
        val id = calendarService.resolve(request.arg(0, usage))
        val renamed = calendarService.update(id, request.rest(1, usage), null, null, null, null)
        return TextResponse("✅ 바꿨다옹\n${CalendarFormats.one(renamed)}", CalendarFormats.eventButtons(renamed))
    }

    @SubCommand("del", aliases = ["delete", "rm"], usage = "/cal del <id>", description = "일정 지우기. 한 번 더 묻는다")
    fun delete(request: BotRequest): TextResponse {
        val event = calendarService.get(calendarService.resolve(request.arg(0, "/cal del <id>")))
        return TextResponse(CalendarFormats.deleteConfirm(event), CalendarFormats.deleteConfirmButtons(event))
    }

    @SubCommand("delok", usage = "/cal delok <id>", description = "일정 지우기 확인 (버튼)")
    fun deleteConfirmed(request: BotRequest): TextResponse {
        val deleted = calendarService.delete(calendarService.resolve(request.arg(0, "/cal delok <id>")))
        return TextResponse("🗑 지웠다옹\n${CalendarFormats.one(deleted)}")
    }

    private fun today(): LocalDate = LocalDate.now(clock)

    companion object {
        private const val LIST_USAGE = "/cal [날짜|날짜~날짜] (날짜: 오늘 · 내일 · 12/24 · 2026-12-24)"
        private const val ADD_USAGE = "/cal add <날짜[~날짜]> [시각[-시각]] <제목> (예: /cal add 내일 15:00 치과, /cal add 12/24~12/26 제주 여행)"
        private const val MOVE_USAGE = "/cal mv <id> <날짜[~날짜]> [시각[-시각]] (예: /cal mv 6p6l5s 12/3 16:00)"
    }
}
