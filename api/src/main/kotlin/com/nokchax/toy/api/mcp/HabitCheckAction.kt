package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.habit.CheckResult
import com.nokchax.toy.common.habit.HabitCheckService
import java.time.LocalDate
import java.time.ZonedDateTime

/** habit_check 의 action 마다 남길 기록 */
enum class HabitCheckAction(
    private val alias: String? = null,
    private val recordWith: HabitCheckService.(HabitCheckRequest) -> CheckResult,
) {
    DONE(recordWith = { done(it.chatId, it.habit, it.on, it.comment, it.now) }),
    SKIP(alias = "SKIPPED", recordWith = { skipWithComment(it) }),
    UNDO(recordWith = { undo(it.chatId, it.habit, it.on) }),
    COMMENT(recordWith = { comment(it.chatId, it.habit, it.on, it.comment ?: botError("코멘트가 비었다옹")) }),
    ;

    fun record(checkService: HabitCheckService, request: HabitCheckRequest): CheckResult = checkService.recordWith(request)

    private fun named(value: String): Boolean = value == name || value == alias

    companion object {
        fun from(value: String): HabitCheckAction = entries.firstOrNull { it.named(value.uppercase()) }
            ?: botError("action 은 ${entries.joinToString(" · ")} 중 하나다옹: $value")
    }
}

data class HabitCheckRequest(
    val chatId: Long,
    val habit: String,
    val on: LocalDate,
    val comment: String?,
    val now: ZonedDateTime,
)

private fun HabitCheckService.skipWithComment(request: HabitCheckRequest): CheckResult {
    val skipped = skip(request.chatId, request.habit, request.on, request.now)
    val text = request.comment ?: return skipped
    return comment(request.chatId, request.habit, request.on, text)
}
