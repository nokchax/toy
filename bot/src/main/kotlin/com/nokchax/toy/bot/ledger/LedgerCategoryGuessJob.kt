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

/**
 * 아무도 분류하지 않은 결제(건너뜀 · 안 묻는 가게)의 분류를 가게 이름으로 추정한다 (LLM).
 * 가게마다 한 번만 부르고, 정한 분류는 가게에 기억해 다음 결제부터는 LLM 없이 쓴다.
 * 조용히 채운다 (메시지를 보내지 않는다). 틀리면 /lg recat 으로 고치면 그 분류를 다시 기억한다.
 */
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

    /** 분류를 정한 가게 수 */
    fun guessPending(): Int {
        if (!interpreter.enabled) return 0
        return lock.withLock {
            var done = 0
            for (task in guessService.pending()) {
                when (guess(task)) {
                    Result.DONE -> done++

                    Result.UNKNOWN -> Unit

                    // 요청 한도 · 서버 오류 · 설정 오류: 다음 가게도 같으니 다음 차례에 다시
                    Result.STOP -> break
                }
            }
            done
        }
    }

    private enum class Result { DONE, UNKNOWN, STOP }

    private fun guess(task: GuessTask): Result = try {
        val label = interpreter.guessCategory(task.merchant, categoryService.choices(task.chatId))
        val categorized = guessService.save(task.merchantId, label, ZonedDateTime.now(clock))
        if (categorized > 0) Result.DONE else Result.UNKNOWN
    } catch (e: InterpretException) {
        if (e.retryable || e.configError) {
            log.warn { "가게 분류 추정 실패, 다음에 다시 (${task.merchant}): ${e.message}" }
            Result.STOP
        } else {
            // 이 가게 이름 탓 (거절 등): 다시 하지 않는다
            log.warn { "가게 분류 추정 포기 (${task.merchant}): ${e.message}" }
            guessService.save(task.merchantId, null, ZonedDateTime.now(clock))
            Result.UNKNOWN
        }
    }
}
