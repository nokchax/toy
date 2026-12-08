package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.ledger.category.GuessTask
import com.nokchax.toy.common.ledger.category.LedgerCategoryGuessService
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import com.nokchax.toy.common.logging.inJob
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.ZonedDateTime
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Component
class LedgerCategoryGuessJob(
    private val guessService: LedgerCategoryGuessService,
    private val categoryService: LedgerCategoryService,
    private val interpreter: AnswerInterpreter,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}
    private val lock = ReentrantLock()

    @Scheduled(fixedDelayString = "\${toy.ledger.guess-interval:60s}")
    fun sweep() {
        inJob("ledger-guess") { guessPending() }
    }

    fun guessPending(): Int {
        if (!interpreter.enabled) return 0
        return lock.withLock { guessService.pending().sweep { guess(it) } }
    }

    private fun guess(task: GuessTask): SweepResult = try {
        val label = interpreter.guessCategory(task.merchant, categoryService.choices(task.chatId))
        val categorized = guessService.save(task.merchantId, label, ZonedDateTime.now(clock))
        if (categorized > 0) SweepResult.DONE else SweepResult.SKIPPED
    } catch (e: InterpretException) {
        if (e.retryLater) {
            log.warn { "가게 분류 추정 실패, 다음에 다시 (${task.merchant}): ${e.message}" }
            SweepResult.STOP
        } else {
            log.warn { "가게 분류 추정 포기 (${task.merchant}): ${e.message}" }
            guessService.save(task.merchantId, null, ZonedDateTime.now(clock))
            SweepResult.SKIPPED
        }
    }
}
