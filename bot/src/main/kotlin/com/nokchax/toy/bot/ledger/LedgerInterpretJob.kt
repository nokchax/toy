package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.telegram.SendException
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import com.nokchax.toy.common.ledger.item.InterpretTask
import com.nokchax.toy.common.ledger.item.LedgerItemService
import com.nokchax.toy.common.ledger.question.LedgerQuestionService
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.inJob
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Component
class LedgerInterpretJob(
    private val itemService: LedgerItemService,
    private val categoryService: LedgerCategoryService,
    private val questionService: LedgerQuestionService,
    private val interpreter: AnswerInterpreter,
    private val sender: TelegramSender,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}
    private val lock = ReentrantLock()
    private var pausedUntil: Instant? = null
    private var configErrorNotified = false

    @Scheduled(fixedDelayString = "\${toy.ledger.interpret-interval:10s}")
    fun sweep() {
        inJob("ledger-interpret") { interpretPending() }
    }

    internal fun resume() = lock.withLock {
        pausedUntil = null
        configErrorNotified = false
    }

    fun interpretPending(): Int {
        if (!interpreter.enabled) return 0
        return lock.withLock {
            if (pausedUntil?.isAfter(clock.instant()) == true) return 0
            itemService.pendingInterpretations().sweep { task ->
                withLogFields(LogFields.QUESTION_ID to task.questionId, LogFields.TRANSACTION_ID to task.transactionId) { interpret(task) }
            }
        }
    }

    private fun interpret(task: InterpretTask): SweepResult = try {
        val interpreted = interpreter.interpret(task.payment, task.answer, categoryService.choices(task.chatId))
        val items = itemService.saveInterpretation(task.questionId, interpreted, clock.now())
        show(task)
        log.info { "답을 품목 ${items.size}개로 바꿈 (대표 분류는 금액이 가장 큰 품목)" }
        configErrorNotified = false
        SweepResult.DONE
    } catch (e: InterpretException) {
        if (e.configError) pause(task, e) else fail(task, e)
    }

    /** 키 · 권한 · 크레딧 오류는 다른 답도 같이 실패하므로 답을 포기하지 않고 쉰다 */
    private fun pause(task: InterpretTask, e: InterpretException): SweepResult {
        log.warn { "해석 ${CONFIG_ERROR_PAUSE.toMinutes()}분 쉼 (설정 오류): ${e.message}" }
        pausedUntil = clock.instant().plus(CONFIG_ERROR_PAUSE)
        notifyConfigError(task.chatId, e.message ?: "")
        return SweepResult.STOP
    }

    private fun fail(task: InterpretTask, e: InterpretException): SweepResult {
        log.warn { "해석 실패 (다시 시도=${e.retryable}): ${e.message} ${e.cause?.javaClass?.simpleName ?: ""}" }
        itemService.interpretFailed(task.questionId, e.message ?: "", giveUp = !e.retryable)
        return SweepResult.SKIPPED
    }

    /** 질문을 보냈으면 그 메시지를 품목으로 바꾸고, 묻지 않고 주문내역으로 채웠으면 새로 알린다 */
    private fun show(task: InterpretTask) {
        val text = LedgerFormats.paymentItems(itemService.paymentItems(task.chatId, task.transactionId))
        val messageId = task.telegramMessageId
        if (messageId == null) announce(task, text) else showItems(task, messageId, text)
    }

    private fun notifyConfigError(chatId: Long, message: String) {
        if (configErrorNotified || !sender.enabled) return
        configErrorNotified = true
        try {
            sender.send(chatId, "⚠️ 가계부 답을 품목으로 바꾸지 못하고 있다옹: $message\n답은 그대로 남아 있고, 고치면 이어서 정리한다옹")
        } catch (e: SendException) {
            if (!e.ignorable) log.warn { "설정 오류 알림 발송 실패: ${e.message}" }
        }
    }

    private fun announce(task: InterpretTask, text: String) {
        if (!sender.enabled) return
        try {
            val messageId = sender.send(task.chatId, "$text\n\n📦 주문내역에서 채웠다옹. 틀렸으면 이 메시지에 답장해서 고쳐줘라옹", LedgerFormats.itemButtons(task.transactionId))
            questionService.attachMessage(task.questionId, messageId)
            log.info { "주문내역으로 채운 결제를 알림 (message=$messageId)" }
        } catch (e: SendException) {
            log.warn { "주문내역 결제 알림 실패: ${e.message}" }
        }
    }

    private fun showItems(task: InterpretTask, messageId: Int, text: String) {
        if (!sender.enabled) return
        try {
            sender.edit(task.chatId, messageId, text, LedgerFormats.itemButtons(task.transactionId))
        } catch (e: SendException) {
            if (!e.ignorable) log.warn { "질문 메시지를 품목으로 바꾸지 못함: ${e.message}" }
        }
    }

    companion object {
        private val CONFIG_ERROR_PAUSE: Duration = Duration.ofMinutes(10)
    }
}
