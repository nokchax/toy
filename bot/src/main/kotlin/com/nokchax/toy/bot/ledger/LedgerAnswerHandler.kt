package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.habit.HabitFormats
import com.nokchax.toy.bot.todo.TodoEditReply
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.habit.HabitCheckService
import org.springframework.stereotype.Component
import java.time.Clock

/** 명령이 아닌 글과 사진에 답한다. 글은 습관 알림의 답장 → 할 일 고치기의 답장 → claude-agent → Claude 가 고른 방법 → 규칙 순서로 맡긴다 */
@Component
class LedgerAnswerHandler(
    private val checkService: HabitCheckService,
    private val todoEditReply: TodoEditReply,
    private val agentAnswerer: AgentAnswerer,
    private val routedAnswerer: RoutedAnswerer,
    private val ruleAnswerer: RuleAnswerer,
    private val photoAnswerer: PhotoAnswerer,
    private val clock: Clock,
) {
    fun handle(chatId: Long, replyToMessageId: Int?, text: String): AnswerOutcome = try {
        habitReply(chatId, replyToMessageId, text)
            ?: todoReply(chatId, replyToMessageId, text)
            ?: agentAnswerer.answer(chatId, replyToMessageId, text)
            ?: routedAnswerer.answer(chatId, replyToMessageId, text)
            ?: ruleAnswerer.answer(chatId, replyToMessageId, text)
    } catch (e: BotException) {
        AnswerOutcome(e.message ?: "기록하지 못했다옹")
    }

    fun handlePhoto(chatId: Long, replyToMessageId: Int?, caption: String?, download: () -> ByteArray): AnswerOutcome = photoAnswerer.answer(chatId, replyToMessageId, caption, download)

    private fun habitReply(chatId: Long, replyToMessageId: Int?, text: String): AnswerOutcome? {
        if (replyToMessageId == null) return null
        val checked = checkService.replyToReminder(chatId, replyToMessageId, text, clock.now()) ?: return null
        return AnswerOutcome(HabitFormats.checked(checked))
    }

    private fun todoReply(chatId: Long, replyToMessageId: Int?, text: String): AnswerOutcome? {
        if (replyToMessageId == null) return null
        val edited = todoEditReply.answer(chatId, replyToMessageId, text) ?: return null
        return AnswerOutcome(edited.text, buttons = edited.buttons)
    }
}
