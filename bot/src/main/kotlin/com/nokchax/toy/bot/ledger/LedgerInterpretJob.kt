package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.telegram.SendException
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.ledger.InterpretTask
import com.nokchax.toy.common.ledger.LedgerCategoryService
import com.nokchax.toy.common.ledger.LedgerItemService
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.ZonedDateTime
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 받은 답을 LLM 으로 품목 · 분류로 바꾼다. 답을 받은 직후가 아니라 주기적으로 훑어서,
 * API 키를 나중에 넣거나 LLM 이 잠깐 실패해도 쌓인 답을 이어서 처리한다.
 * 끝나면 질문 메시지를 품목으로 바꾼다.
 */
@Component
class LedgerInterpretJob(
    private val itemService: LedgerItemService,
    private val categoryService: LedgerCategoryService,
    private val interpreter: AnswerInterpreter,
    private val sender: TelegramSender,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}
    private val lock = ReentrantLock()

    @Scheduled(fixedDelayString = "\${toy.ledger.interpret-interval:10s}")
    fun sweep() {
        interpretPending()
    }

    /** 품목으로 바꾼 답 수 */
    fun interpretPending(): Int {
        if (!interpreter.enabled) return 0
        return lock.withLock { itemService.pendingInterpretations().count { interpret(it) } }
    }

    private fun interpret(task: InterpretTask): Boolean = try {
        val interpreted = interpreter.interpret(task.payment, task.answer, categoryService.choices(task.chatId))
        val items = itemService.saveInterpretation(task.questionId, interpreted, ZonedDateTime.now(clock))
        task.telegramMessageId?.let { showItems(task, it, LedgerFormats.interpreted(task.payment, task.answer, items)) }
        log.info { "ledger question#${task.questionId} → items ${items.size}" }
        true
    } catch (e: InterpretException) {
        log.warn { "ledger question#${task.questionId} interpret failed (retryable=${e.retryable}): ${e.message}" }
        itemService.interpretFailed(task.questionId, e.message ?: "", giveUp = !e.retryable)
        false
    }

    private fun showItems(task: InterpretTask, messageId: Int, text: String) {
        if (!sender.enabled) return
        try {
            sender.edit(task.chatId, messageId, text)
        } catch (e: SendException) {
            if (!e.ignorable) log.warn { "ledger question#${task.questionId} edit failed: ${e.message}" }
        }
    }
}
