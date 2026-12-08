package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.telegram.SendException
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.ledger.item.LedgerItemService
import com.nokchax.toy.common.ledger.item.PaymentItems
import com.nokchax.toy.common.ledger.question.LedgerQuestionService
import com.nokchax.toy.common.ledger.question.QuestionView
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.inJob
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Component
class LedgerQuestionDispatcher(
    private val questionService: LedgerQuestionService,
    private val itemService: LedgerItemService,
    private val sender: TelegramSender,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}
    private val lock = ReentrantLock()

    @Scheduled(fixedDelayString = "\${toy.ledger.question-sweep-interval:5s}")
    fun sweep() {
        inJob("ledger-question") { sendDue() }
    }

    fun sendDue(): Int {
        if (!sender.enabled) return 0
        return lock.withLock {
            questionService.due(ZonedDateTime.now(clock)).count {
                withLogFields(LogFields.QUESTION_ID to it.id, LogFields.TRANSACTION_ID to it.transactionId) {
                    val filled = itemService.fillFromHistory(it.id, ZonedDateTime.now(clock)) ?: return@withLogFields ask(it)
                    announce(it, filled)
                    false
                }
            }
        }
    }

    private fun announce(question: QuestionView, filled: PaymentItems) {
        try {
            val messageId = sender.send(question.chatId, LedgerFormats.filledFromHistory(filled), LedgerFormats.itemButtons(filled.transactionId))
            questionService.attachMessage(question.id, messageId)
            log.info { "지난 품목으로 채운 결제를 알림 (message=$messageId)" }
        } catch (e: SendException) {
            log.warn { "지난 품목으로 채운 결제 알림 실패: ${e.message}" }
        }
    }

    private fun ask(question: QuestionView): Boolean = try {
        val messageId = sender.send(question.chatId, LedgerFormats.question(question), LedgerFormats.questionButtons(question))
        questionService.markAsked(question.id, messageId, ZonedDateTime.now(clock))
        log.info { "질문 보냄 (message=$messageId)" }
        true
    } catch (e: SendException) {
        log.warn { "질문 발송 실패 (다시 안 보냄=${e.permanent}): ${e.message}" }
        if (e.permanent) {
            questionService.giveUp(question.id)
        } else {
            questionService.retryLater(question.id, ZonedDateTime.now(clock), e.retryAfter ?: RETRY_DELAY)
        }
        false
    }

    companion object {
        private val RETRY_DELAY = Duration.ofMinutes(1)
    }
}
