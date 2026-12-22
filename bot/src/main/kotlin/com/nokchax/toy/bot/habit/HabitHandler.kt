package com.nokchax.toy.bot.habit

import com.nokchax.toy.bot.command.BotCommand
import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandHandler
import com.nokchax.toy.bot.command.SubCommand
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.habit.CheckResult
import com.nokchax.toy.common.habit.HabitScheduleText
import com.nokchax.toy.common.habit.HabitService
import com.nokchax.toy.common.habit.ReminderSetting
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate
import java.time.ZonedDateTime

@Component
@BotCommand("habit", aliases = ["hb"], description = "습관 (알림 · 완료 기록)")
class HabitHandler(
    private val habitService: HabitService,
    private val clock: Clock,
) : CommandHandler {

    @SubCommand("", aliases = ["today"], usage = "/hb", description = "오늘 할 습관과 이번 주에 채울 수 있는 습관")
    fun today(request: BotRequest): TextResponse {
        val today = habitService.today(request.chatId, today())
        return TextResponse(HabitFormats.today(today), HabitFormats.todayButtons(today))
    }

    @SubCommand("list", aliases = ["ls"], usage = "/hb list", description = "습관 목록")
    fun list(request: BotRequest) = TextResponse(HabitFormats.list(habitService.list(request.chatId)))

    @SubCommand("add", aliases = ["a"], usage = ADD_USAGE, description = "습관 등록 (요일을 안 주면 매일, 알림 기본은 제시간)")
    fun add(request: BotRequest): TextResponse {
        request.arg(0, ADD_USAGE)
        val split = request.args.indices.drop(1).firstOrNull { HabitScheduleText.startsSchedule(request.args[it]) || request.args[it].startsWith("알림") } ?: 1
        val name = request.args.take(split).joinToString(" ")
        val (schedule, reminder) = scheduleAndReminder(request.args.drop(split), ADD_USAGE)
        val habit = habitService.add(request.chatId, name, HabitScheduleText.parse(schedule ?: botError(ADD_USAGE)), if (reminder == null) 0 else reminder.minutes, today())
        return TextResponse("✅ 등록했다옹\n${HabitFormats.one(habit)}")
    }

    @SubCommand("edit", aliases = ["e"], usage = EDIT_USAGE, description = "습관 바꾸기 (일정 · 알림 · 이름)")
    fun edit(request: BotRequest): TextResponse {
        request.arg(0, EDIT_USAGE)
        val at = request.args.indices.drop(1).firstOrNull { request.args[it] in EDIT_FIELDS } ?: botError(EDIT_USAGE)
        val ref = request.args.take(at).joinToString(" ")
        val value = request.rest(at + 1, EDIT_USAGE)
        val habit = when (request.args[at]) {
            "일정", "시간", "schedule" -> habitService.update(request.chatId, ref, null, HabitScheduleText.parse(value), null)
            "알림", "reminder" -> habitService.update(request.chatId, ref, null, null, ReminderSetting(HabitScheduleText.reminder(value)))
            "이름", "name" -> habitService.update(request.chatId, ref, value, null, null)
            else -> botError(EDIT_USAGE)
        }
        return TextResponse("✏️ 바꿨다옹\n${HabitFormats.one(habit)}")
    }

    @SubCommand("pause", usage = "/hb pause <습관>", description = "당분간 쉬기 (알림 없음, 못한 날 · 달성률에서 빠짐, 기록은 그대로)")
    fun pause(request: BotRequest) = TextResponse(HabitFormats.paused(habitService.pause(request.chatId, request.rest(0, "/hb pause <습관>"), today(), today())))

    @SubCommand("resume", usage = "/hb resume <습관>", description = "쉬던 습관을 오늘부터 다시")
    fun resume(request: BotRequest) = TextResponse(HabitFormats.resumed(habitService.resume(request.chatId, request.rest(0, "/hb resume <습관>"), today())))

    @SubCommand("del", aliases = ["delete", "rm"], usage = "/hb del <습관>", description = "습관과 기록 지우기. 한 번 더 묻는다")
    fun delete(request: BotRequest): TextResponse {
        val habit = habitService.get(request.chatId, request.rest(0, "/hb del <습관>"))
        return TextResponse(HabitFormats.deleteConfirm(habit), HabitFormats.deleteButtons(habit.id))
    }

    @SubCommand("delok", usage = "/hb delok <습관 id>", description = "습관 지우기 확인 (버튼)")
    fun deleteConfirmed(request: BotRequest): TextResponse {
        val habit = habitService.delete(request.chatId, request.longArg(0, "/hb delok <습관 id>").toString())
        return TextResponse("🗑 ${habit.name} 습관을 지웠다옹")
    }

    @SubCommand("done", aliases = ["d"], usage = "/hb done <습관> [코멘트]", description = "완료 (할 시각 전에도). 오늘 할 날이 아니면 이번 주에 놓친 날을 채운다")
    fun done(request: BotRequest): TextResponse {
        val usage = "/hb done <습관> [코멘트]"
        val (ref, rest) = habitAndRest(request, usage)
        return checked(habitService.done(request.chatId, ref, today(), rest.joinToString(" ").ifBlank { null }, now()))
    }

    @SubCommand("ok", usage = "/hb ok <기록 id>", description = "알림의 완료 (버튼)")
    fun ok(request: BotRequest) = checked(habitService.doneByCheck(request.chatId, request.longArg(0, "/hb ok <기록 id>"), now()))

    @SubCommand("rest", usage = "/hb rest <기록 id>", description = "알림의 오늘은 쉼 (버튼)")
    fun rest(request: BotRequest) = checked(habitService.skipByCheck(request.chatId, request.longArg(0, "/hb rest <기록 id>"), now()))

    @SubCommand("skip", usage = "/hb skip <습관>", description = "오늘은 쉼 (못한 것과 따로 센다)")
    fun skip(request: BotRequest) = checked(habitService.skip(request.chatId, request.rest(0, "/hb skip <습관>"), today(), now()))

    @SubCommand("undo", usage = "/hb undo <습관>", description = "오늘 남긴 완료 · 쉼 되돌리기")
    fun undo(request: BotRequest) = checked(habitService.undo(request.chatId, request.rest(0, "/hb undo <습관>"), today()))

    @SubCommand("memo", aliases = ["m"], usage = "/hb memo <습관> <코멘트>", description = "오늘 기록에 코멘트 (알림에 답장해도 된다)")
    fun memo(request: BotRequest): TextResponse {
        val usage = "/hb memo <습관> <코멘트>"
        val (ref, rest) = habitAndRest(request, usage)
        return checked(habitService.comment(request.chatId, ref, today(), rest.joinToString(" ").ifBlank { botError(usage) }))
    }

    @SubCommand("stat", aliases = ["s"], usage = "/hb stat <습관> [주 수]", description = "최근 기록 (기본 4주) · 달성률 · 연속")
    fun stat(request: BotRequest): TextResponse {
        val usage = "/hb stat <습관> [주 수]"
        val (ref, rest) = habitAndRest(request, usage)
        val weeks = rest.singleOrNull()?.let { it.toLongOrNull()?.coerceIn(1, MAX_WEEKS) ?: botError(usage) } ?: if (rest.isEmpty()) DEFAULT_WEEKS else botError(usage)
        val today = today()
        val from = HabitService.monday(today).minusWeeks(weeks - 1)
        return TextResponse(HabitFormats.history(habitService.history(request.chatId, ref, from, from.plusWeeks(weeks).minusDays(1), today)))
    }

    private fun checked(result: CheckResult) = TextResponse(HabitFormats.checked(result))

    private fun habitAndRest(request: BotRequest, usage: String): Pair<String, List<String>> {
        val args = request.args.ifEmpty { botError(usage) }
        val names = habitService.list(request.chatId).map { it.name.lowercase() }.toSet()
        val k = (args.size downTo 1).firstOrNull { args.take(it).joinToString(" ").lowercase() in names } ?: 1
        return args.take(k).joinToString(" ") to args.drop(k)
    }

    private fun scheduleAndReminder(args: List<String>, usage: String): Pair<String?, ReminderSetting?> {
        val at = args.indexOfFirst { it.startsWith("알림") }
        if (at < 0) return args.joinToString(" ").ifBlank { null } to null
        val reminderText = (listOf(args[at].removePrefix("알림")) + args.drop(at + 1)).joinToString(" ").ifBlank { botError(usage) }
        return args.take(at).joinToString(" ").ifBlank { null } to ReminderSetting(HabitScheduleText.reminder(reminderText))
    }

    private fun now(): ZonedDateTime = ZonedDateTime.now(clock)

    private fun today(): LocalDate = LocalDate.now(clock)

    companion object {
        private const val ADD_USAGE = "/hb add <이름> <일정> [알림 제시간|10분전|없음] (예: /hb add 운동 월수금 19:00, /hb add 아침 운동 평일 07:00, /hb add 약 매일 08:00 알림 10분전)"
        private const val EDIT_USAGE = "/hb edit <습관> 일정|알림|이름 <값> (예: /hb edit 운동 일정 화목 07:00, /hb edit 아침 운동 알림 30분전)"
        private val EDIT_FIELDS = setOf("일정", "시간", "schedule", "알림", "reminder", "이름", "name")
        private const val DEFAULT_WEEKS = 4L
        private const val MAX_WEEKS = 26L
    }
}
