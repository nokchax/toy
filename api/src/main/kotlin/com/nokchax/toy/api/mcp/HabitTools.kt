package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.toIsoDate
import com.nokchax.toy.common.habit.CheckResult
import com.nokchax.toy.common.habit.HabitHistory
import com.nokchax.toy.common.habit.HabitScheduleText
import com.nokchax.toy.common.habit.HabitService
import com.nokchax.toy.common.habit.HabitView
import com.nokchax.toy.common.habit.ReminderSetting
import com.nokchax.toy.common.habit.TodayHabits
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate
import java.time.ZonedDateTime

@Component
class HabitTools(
    private val habitService: HabitService,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @McpTool(name = "habit_list", description = "습관 목록: id · 이름 · 일정(요일별 시각) · 알림 · 쉬는 중이면 paused 와 쉬기 시작한 날(pausedOn)")
    fun list(): List<HabitView> = habitService.list(chatId)

    @McpTool(
        name = "habit_today",
        description = "오늘 해야 하는 습관(시각 순)과 상태(DONE · MADE_UP · SKIPPED · PENDING), 이번 주에 놓쳐서 오늘 하면 채울 수 있는 날(fillable)",
    )
    fun today(): TodayHabits = habitService.today(chatId, LocalDate.now(clock))

    @McpTool(
        name = "habit_history",
        description = "습관 하나의 날마다 기록 (OFF 해야 하는 날 아님 · DONE · MADE_UP 그 주 다른 날에 채움 · SKIPPED 쉼 · PAUSED 쉬는 기간 · MISSED 못함 · PENDING 오늘 · UPCOMING) " +
            "과 달성률(%) · 지금 연속 · 최장 연속. 쉬는 기간은 달성률에서 빠지고 연속을 끊지 않는다. 코멘트도 함께",
    )
    fun history(
        @McpToolParam(description = "습관 id 또는 이름") habit: String,
        @McpToolParam(description = "시작 날짜 yyyy-MM-dd. 없으면 4주 전 월요일", required = false) from: String?,
        @McpToolParam(description = "끝 날짜 yyyy-MM-dd. 없으면 오늘", required = false) to: String?,
    ): HabitHistory {
        val today = LocalDate.now(clock)
        val start = from?.toIsoDate() ?: HabitService.monday(today).minusWeeks(3)
        return habitService.history(chatId, habit, start, to?.toIsoDate() ?: today, today)
    }

    @McpTool(name = "habit_add", description = "습관 등록. 알림은 기본 제시간. 등록한 습관을 돌려준다")
    fun add(
        @McpToolParam(description = "이름 (32자까지, 띄어쓰기 가능, 예: 아침 운동)") name: String,
        @McpToolParam(description = "일정 글. \"08:00\"(매일) · \"월수금 19:00\" · \"평일 21:00 주말 10:00\" (요일마다 시각 하나)") schedule: String,
        @McpToolParam(description = "알림: \"제시간\"(기본) · \"10분전\" · \"1시간전\" · \"없음\"", required = false) reminder: String?,
    ): HabitView = habitService.add(chatId, name, HabitScheduleText.parse(schedule), reminder?.let { HabitScheduleText.reminder(it) } ?: 0, LocalDate.now(clock))

    @McpTool(name = "habit_update", description = "습관 바꾸기. 넘긴 것만 바꾼다 (일정을 주면 요일별 시각 전체가 바뀐다). 바꾼 습관을 돌려준다")
    fun update(
        @McpToolParam(description = "습관 id 또는 이름") habit: String,
        @McpToolParam(description = "새 이름", required = false) name: String?,
        @McpToolParam(description = "새 일정 글 (habit_add 와 같은 형식)", required = false) schedule: String?,
        @McpToolParam(description = "새 알림: \"제시간\" · \"10분전\" · \"1시간전\" · \"없음\"", required = false) reminder: String?,
    ): HabitView = habitService.update(
        chatId,
        habit,
        name,
        schedule?.let { HabitScheduleText.parse(it) },
        reminder?.let { ReminderSetting(HabitScheduleText.reminder(it)) },
    )

    @McpTool(
        name = "habit_pause",
        description = "습관을 당분간 쉰다 (기록은 그대로). 쉬는 동안은 알림이 없고 habit_today 에 나오지 않으며, 못한 날 · 달성률에 들어가지 않는다. " +
            "habit_resume 으로 다시 시작. 바뀐 습관을 돌려준다",
    )
    fun pause(
        @McpToolParam(description = "습관 id 또는 이름") habit: String,
        @McpToolParam(description = "쉬기 시작하는 날 yyyy-MM-dd. 없으면 오늘. 지난 날을 주면 그 날부터 못한 날도 쉬는 기간이 된다 (완료 · 쉼 기록은 그대로)", required = false) from: String?,
    ): HabitView {
        val today = LocalDate.now(clock)
        return habitService.pause(chatId, habit, from?.toIsoDate() ?: today, today)
    }

    @McpTool(name = "habit_resume", description = "쉬던 습관을 오늘부터 다시 한다. 오늘 쉬기 시작했으면 쉰 기록 없이 되돌린다. 바뀐 습관을 돌려준다")
    fun resume(
        @McpToolParam(description = "습관 id 또는 이름") habit: String,
    ): HabitView = habitService.resume(chatId, habit, LocalDate.now(clock))

    @McpTool(name = "habit_delete", description = "습관과 그 기록을 모두 지운다. 되돌릴 수 없다. 지운 습관을 돌려준다")
    fun delete(
        @McpToolParam(description = "습관 id 또는 이름") habit: String,
    ): HabitView = habitService.delete(chatId, habit)

    @McpTool(
        name = "habit_check",
        description = "습관 했음 · 쉼 · 되돌리기 · 코멘트. DONE: 그 날 한 것 (할 시각 전이어도 된다). 그 날 할 몫이 없거나 이미 했으면, 매일 하는 습관이 아닐 때 " +
            "그 주(월요일 시작)에 놓친 가장 이른 날을 채운다. SKIP: 그 날은 쉼 (해야 하는 날만). UNDO: 그 날 남긴 완료 · 쉼 되돌리기. " +
            "COMMENT: 그 날 기록에 코멘트만 (DONE 에도 comment 를 같이 줄 수 있다). 남긴 기록을 돌려준다",
    )
    fun check(
        @McpToolParam(description = "습관 id 또는 이름") habit: String,
        @McpToolParam(description = "DONE | SKIP | UNDO | COMMENT") action: String,
        @McpToolParam(description = "한 날 yyyy-MM-dd. 없으면 오늘 (\"어제 했어\" 면 어제)", required = false) date: String?,
        @McpToolParam(description = "코멘트 (사람이 한 말 그대로, 500자까지)", required = false) comment: String?,
    ): CheckResult {
        val on = date?.toIsoDate() ?: LocalDate.now(clock)
        val now = ZonedDateTime.now(clock)
        return when (action.uppercase()) {
            "DONE" -> habitService.done(chatId, habit, on, comment, now)
            "SKIP", "SKIPPED" -> habitService.skip(chatId, habit, on, now).let { skipped -> comment?.let { habitService.comment(chatId, habit, on, it) } ?: skipped }
            "UNDO" -> habitService.undo(chatId, habit, on)
            "COMMENT" -> habitService.comment(chatId, habit, on, comment ?: botError("코멘트가 비었다옹"))
            else -> botError("action 은 DONE · SKIP · UNDO · COMMENT 중 하나다옹: $action")
        }
    }
}
