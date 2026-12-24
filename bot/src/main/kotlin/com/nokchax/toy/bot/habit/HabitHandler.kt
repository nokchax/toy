package com.nokchax.toy.bot.habit

import com.nokchax.toy.bot.command.BotCommand
import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandHandler
import com.nokchax.toy.bot.command.SubCommand
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.monday
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.function.today
import com.nokchax.toy.common.habit.CheckResult
import com.nokchax.toy.common.habit.HabitCheckService
import com.nokchax.toy.common.habit.HabitQueryService
import com.nokchax.toy.common.habit.HabitService
import org.springframework.stereotype.Component
import java.time.Clock

@Component
@BotCommand("habit", aliases = ["hb"], description = "습관 (알림 · 완료 기록)")
class HabitHandler(
    private val habitService: HabitService,
    private val habitQueryService: HabitQueryService,
    private val checkService: HabitCheckService,
    private val clock: Clock,
) : CommandHandler {

    @SubCommand("", aliases = ["today"], usage = "/hb", description = "오늘 할 습관과 이번 주에 채울 수 있는 습관")
    fun today(request: BotRequest): TextResponse {
        val today = habitQueryService.today(request.chatId, clock.today())
        return TextResponse(HabitFormats.today(today), HabitFormats.todayButtons(today))
    }

    @SubCommand("list", aliases = ["ls"], usage = "/hb list", description = "습관 목록")
    fun list(request: BotRequest) = TextResponse(HabitFormats.list(habitService.list(request.chatId)))

    @SubCommand("add", aliases = ["a"], usage = ADD_USAGE, description = "습관 등록 (요일을 안 주면 매일, 알림 기본은 제시간)")
    fun add(request: BotRequest): TextResponse {
        val new = NewHabitArgs.parse(request.args, ADD_USAGE)
        val habit = habitService.add(request.chatId, new.name, new.schedule, new.reminderMinutes, clock.today())
        return TextResponse("✅ 등록했다옹\n${HabitFormats.one(habit)}")
    }

    @SubCommand("edit", aliases = ["e"], usage = EDIT_USAGE, description = "습관 바꾸기 (일정 · 알림 · 이름)")
    fun edit(request: BotRequest): TextResponse {
        val (fieldAt, field) = request.args.withIndex().drop(1).firstNotNullOfOrNull { (index, word) -> HabitField.from(word)?.let { index to it } } ?: botError(EDIT_USAGE)
        val ref = request.args.take(fieldAt).joinToString(" ")
        val habit = field.update(habitService, request.chatId, ref, request.rest(fieldAt + 1, EDIT_USAGE))
        return TextResponse("✏️ 바꿨다옹\n${HabitFormats.one(habit)}")
    }

    @SubCommand("pause", usage = PAUSE_USAGE, description = "당분간 쉬기 (알림 없음, 못한 날 · 달성률에서 빠짐, 기록은 그대로)")
    fun pause(request: BotRequest) = TextResponse(HabitFormats.paused(habitService.pause(request.chatId, request.rest(0, PAUSE_USAGE), clock.today(), clock.today())))

    @SubCommand("resume", usage = RESUME_USAGE, description = "쉬던 습관을 오늘부터 다시")
    fun resume(request: BotRequest) = TextResponse(HabitFormats.resumed(habitService.resume(request.chatId, request.rest(0, RESUME_USAGE), clock.today())))

    @SubCommand("del", aliases = ["delete", "rm"], usage = DELETE_USAGE, description = "습관과 기록 지우기. 한 번 더 묻는다")
    fun delete(request: BotRequest): TextResponse {
        val habit = habitService.get(request.chatId, request.rest(0, DELETE_USAGE))
        return TextResponse(HabitFormats.deleteConfirm(habit), HabitFormats.deleteButtons(habit.id))
    }

    @SubCommand("delok", usage = DELETE_OK_USAGE, description = "습관 지우기 확인 (버튼)")
    fun deleteConfirmed(request: BotRequest): TextResponse {
        val habit = habitService.delete(request.chatId, request.longArg(0, DELETE_OK_USAGE).toString())
        return TextResponse("🗑 ${habit.name} 습관을 지웠다옹")
    }

    @SubCommand("done", aliases = ["d"], usage = DONE_USAGE, description = "완료 (할 시각 전에도). 오늘 할 날이 아니면 이번 주에 놓친 날을 채운다")
    fun done(request: BotRequest): TextResponse {
        val (ref, rest) = habitAndRest(request, DONE_USAGE)
        return checked(checkService.done(request.chatId, ref, clock.today(), rest.joinToString(" ").ifBlank { null }, clock.now()))
    }

    @SubCommand("ok", usage = OK_USAGE, description = "알림의 완료 (버튼)")
    fun ok(request: BotRequest) = checked(checkService.doneByCheck(request.chatId, request.longArg(0, OK_USAGE), clock.now()))

    @SubCommand("rest", usage = REST_USAGE, description = "알림의 오늘은 쉼 (버튼)")
    fun rest(request: BotRequest) = checked(checkService.skipByCheck(request.chatId, request.longArg(0, REST_USAGE), clock.now()))

    @SubCommand("skip", usage = SKIP_USAGE, description = "오늘은 쉼 (못한 것과 따로 센다)")
    fun skip(request: BotRequest) = checked(checkService.skip(request.chatId, request.rest(0, SKIP_USAGE), clock.today(), null, clock.now()))

    @SubCommand("undo", usage = UNDO_USAGE, description = "오늘 남긴 완료 · 쉼 되돌리기")
    fun undo(request: BotRequest) = checked(checkService.undo(request.chatId, request.rest(0, UNDO_USAGE), clock.today()))

    @SubCommand("memo", aliases = ["m"], usage = MEMO_USAGE, description = "오늘 기록에 코멘트 (알림에 답장해도 된다)")
    fun memo(request: BotRequest): TextResponse {
        val (ref, rest) = habitAndRest(request, MEMO_USAGE)
        return checked(checkService.comment(request.chatId, ref, clock.today(), rest.joinToString(" ").ifBlank { botError(MEMO_USAGE) }))
    }

    @SubCommand("stat", aliases = ["s"], usage = STAT_USAGE, description = "최근 기록 (기본 4주) · 달성률 · 연속")
    fun stat(request: BotRequest): TextResponse {
        val (ref, rest) = habitAndRest(request, STAT_USAGE)
        val weeks = weeks(rest)
        val today = clock.today()
        val from = today.monday().minusWeeks(weeks - 1)
        return TextResponse(HabitFormats.history(habitQueryService.history(request.chatId, ref, from, from.plusWeeks(weeks).minusDays(1), today)))
    }

    private fun checked(result: CheckResult) = TextResponse(HabitFormats.checked(result))

    private fun weeks(args: List<String>): Long {
        if (args.isEmpty()) return DEFAULT_WEEKS
        val weeks = args.singleOrNull()?.toLongOrNull() ?: botError(STAT_USAGE)
        return weeks.coerceIn(1, MAX_WEEKS)
    }

    /** 이름에 띄어쓰기가 있을 수 있어서, 등록한 이름과 맞는 가장 긴 앞부분을 습관으로 본다 */
    private fun habitAndRest(request: BotRequest, usage: String): Pair<String, List<String>> {
        val args = request.args.ifEmpty { botError(usage) }
        val names = habitService.list(request.chatId).map { it.name.lowercase() }.toSet()
        val nameLength = (args.size downTo 1).firstOrNull { args.take(it).joinToString(" ").lowercase() in names } ?: 1
        return args.take(nameLength).joinToString(" ") to args.drop(nameLength)
    }

    companion object {
        private const val ADD_USAGE = "/hb add <이름> <일정> [알림 제시간|10분전|없음] (예: /hb add 운동 월수금 19:00, /hb add 아침 운동 평일 07:00, /hb add 약 매일 08:00 알림 10분전)"
        private const val EDIT_USAGE = "/hb edit <습관> 일정|알림|이름 <값> (예: /hb edit 운동 일정 화목 07:00, /hb edit 아침 운동 알림 30분전)"
        private const val PAUSE_USAGE = "/hb pause <습관>"
        private const val RESUME_USAGE = "/hb resume <습관>"
        private const val DELETE_USAGE = "/hb del <습관>"
        private const val DELETE_OK_USAGE = "/hb delok <습관 id>"
        private const val DONE_USAGE = "/hb done <습관> [코멘트]"
        private const val OK_USAGE = "/hb ok <기록 id>"
        private const val REST_USAGE = "/hb rest <기록 id>"
        private const val SKIP_USAGE = "/hb skip <습관>"
        private const val UNDO_USAGE = "/hb undo <습관>"
        private const val MEMO_USAGE = "/hb memo <습관> <코멘트>"
        private const val STAT_USAGE = "/hb stat <습관> [주 수]"
        private const val DEFAULT_WEEKS = 4L
        private const val MAX_WEEKS = 26L
    }
}
