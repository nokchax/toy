package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.telegram.SendException
import com.nokchax.toy.bot.telegram.TelegramSender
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
    private val questionService: LedgerQuestionService,
    private val interpreter: AnswerInterpreter,
    private val sender: TelegramSender,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}
    private val lock = ReentrantLock()

    @Scheduled(fixedDelayString = "\${toy.ledger.interpret-interval:10s}")
    fun sweep() {
        inJob("ledger-interpret") { interpretPending() }
    }

    /** 키 · 권한 · 크레딧 오류가 나면 이때까지 쉰다 */
    private var pausedUntil: Instant? = null

    /** 설정 오류를 알렸는지. 한 번 성공하면 다시 알릴 수 있게 풀린다 */
    private var configErrorNotified = false

    /** 쉬는 중이면 바로 다시 시작한다 (테스트) */
    internal fun resume() = lock.withLock {
        pausedUntil = null
        configErrorNotified = false
    }

    /** 품목으로 바꾼 답 수 */
    fun interpretPending(): Int {
        if (!interpreter.enabled) return 0
        return lock.withLock {
            if (pausedUntil?.isAfter(clock.instant()) == true) return 0
            var done = 0
            for (task in itemService.pendingInterpretations()) {
                val result = withLogFields(LogFields.QUESTION_ID to task.questionId, LogFields.TRANSACTION_ID to task.transactionId) { interpret(task) }
                when (result) {
                    Result.DONE -> done++

                    Result.FAILED -> Unit

                    // 다음 답도 같은 이유로 실패하니 멈춘다
                    Result.CONFIG_ERROR -> break
                }
            }
            done
        }
    }

    private enum class Result { DONE, FAILED, CONFIG_ERROR }

    private fun interpret(task: InterpretTask): Result = try {
        val interpreted = interpreter.interpret(task.payment, task.answer, categoryService.choices(task.chatId))
        val items = itemService.saveInterpretation(task.questionId, interpreted, ZonedDateTime.now(clock))
        // 자동 태그도 보이게 결제 전체 보기로 그린다
        val text = LedgerFormats.paymentItems(itemService.paymentItems(task.chatId, task.transactionId))
        // 질문 메시지가 없으면 묻지 않고 채운 결제(주문내역): 새 메시지로 알린다
        task.telegramMessageId?.let { showItems(task, it, text) } ?: announce(task, text)
        log.info { "답을 품목 ${items.size}개로 바꿈 (대표 분류는 금액이 가장 큰 품목)" }
        configErrorNotified = false
        Result.DONE
    } catch (e: InterpretException) {
        if (e.configError) {
            // 답 탓이 아니라서 시도 횟수를 쓰지 않는다. 설정을 고치면 쌓인 답을 그대로 처리한다
            log.warn { "해석 ${CONFIG_ERROR_PAUSE.toMinutes()}분 쉼 (설정 오류): ${e.message}" }
            pausedUntil = clock.instant().plus(CONFIG_ERROR_PAUSE)
            notifyConfigError(task.chatId, e.message ?: "")
            Result.CONFIG_ERROR
        } else {
            log.warn { "해석 실패 (다시 시도=${e.retryable}): ${e.message} ${e.cause?.javaClass?.simpleName ?: ""}" }
            itemService.interpretFailed(task.questionId, e.message ?: "", giveUp = !e.retryable)
            Result.FAILED
        }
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

    /** 주문내역으로 채운 결제를 알린다. 이 메시지에 답장하면 말로 고칠 수 있게 질문에 메시지 id 를 단다 */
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
