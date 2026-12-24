package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.domain.ledger.ChatDirection
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.ledger.chat.ChatLine
import com.nokchax.toy.common.ledger.chat.LedgerChatService
import com.nokchax.toy.common.ledger.query.LedgerQueryService
import com.nokchax.toy.common.ledger.question.LedgerQuestionAnswerService
import com.nokchax.toy.common.ledger.question.LedgerQuestionQueryService
import com.nokchax.toy.common.ledger.summary.LedgerSummaryService
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.time.Clock

/** 글을 어떻게 처리할지 Claude 가 고르고, 고른 대로 한다 */
@Component
class RoutedAnswerer(
    private val router: MessageRouter,
    private val actions: LedgerAnswerActions,
    private val answerService: LedgerQuestionAnswerService,
    private val questionQueryService: LedgerQuestionQueryService,
    private val queryService: LedgerQueryService,
    private val summaryService: LedgerSummaryService,
    private val chatService: LedgerChatService,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}

    /** Claude 를 쓸 수 없으면 null */
    fun answer(chatId: Long, replyToMessageId: Int?, text: String): AnswerOutcome? {
        if (!router.enabled) return null
        val context = context(chatId, replyToMessageId, text)
        val decision = decide(context) ?: return null
        return withLogFields(LogFields.TRANSACTION_ID to decision.transactionId, LogFields.QUESTION_ID to decision.questionId) {
            execute(chatId, context, decision)
        }
    }

    private fun context(chatId: Long, replyToMessageId: Int?, text: String): RouteContext {
        val now = clock.now()
        return RouteContext(
            text = text,
            now = now,
            replyToMessageId = replyToMessageId,
            replyTo = replyToMessageId?.let { repliedLine(chatId, it) },
            openQuestions = questionQueryService.openQuestions(chatId),
            recentPayments = queryService.transactions(chatId, now.minusDays(RECENT_DAYS)).take(RECENT_PAYMENTS),
            conversation = conversationBefore(chatId, text),
        )
    }

    private fun repliedLine(chatId: Long, messageId: Int): ChatLine? = chatService.botMessage(chatId, messageId)
        ?: questionQueryService.byMessage(chatId, messageId)?.let { ChatLine(ChatDirection.OUT, LedgerFormats.closed(it), messageId, null, it.transactionId, it.paidAt) }

    /** 지금 처리하는 글도 이미 기록돼 있으면 뺀다 */
    private fun conversationBefore(chatId: Long, text: String): List<ChatLine> {
        val lines = chatService.recent(chatId)
        val last = lines.lastOrNull() ?: return lines
        return if (last.direction == ChatDirection.IN && last.text == text) lines.dropLast(1) else lines
    }

    private fun decide(context: RouteContext): RouteDecision? {
        val decision = try {
            router.route(context)
        } catch (e: InterpretException) {
            log.warn { "처리 방법을 고르지 못해 규칙으로 처리: ${e.message}" }
            return null
        }
        log.atInfo {
            message = "일반 글 처리 방법 고름"
            payload = mapOf("routeAction" to decision.action.name, "routeReason" to decision.reason)
        }
        return decision
    }

    private fun execute(chatId: Long, context: RouteContext, decision: RouteDecision): AnswerOutcome = when (decision.action) {
        RouteAction.ANSWER -> answerQuestion(chatId, context, decision)
        RouteAction.REVISE -> onKnownPayment(context, decision, "고칠 결제를 정하지 못함") { actions.revise(chatId, it, context.text) }
        RouteAction.DELETE -> onKnownPayment(context, decision, "지울 결제를 정하지 못함") { actions.confirmDelete(chatId, it) }
        RouteAction.FIND_DELETE -> findDelete(chatId, context, decision)
        RouteAction.MANUAL -> actions.recordManual(chatId, context.text) { unhandled(context, decision, "지출로 읽지 못함 (금액이나 가게를 찾지 못함)") }
        RouteAction.SUMMARY -> AnswerOutcome(LedgerSummaryFormats.overview(summaryService.overview(chatId, context.now)))
        RouteAction.UNCLEAR -> unhandled(context, decision, null)
    }

    /** 답장이면 Claude 가 고른 질문을 쓰지 않고, 답장한 질문에만 답을 단다 */
    private fun answerQuestion(chatId: Long, context: RouteContext, decision: RouteDecision): AnswerOutcome {
        val question = if (context.replyToMessageId == null) {
            context.openQuestions.find { it.id == decision.questionId }
                ?: return unhandled(context, decision, "답할 질문 ${decision.questionId?.let { "#$it" } ?: ""}을(를) 답을 기다리는 질문에서 찾지 못함")
        } else {
            context.repliedQuestion ?: return unhandled(context, decision, "답장한 메시지가 답을 기다리는 질문이 아님")
        }
        return actions.answered(answerService.answerQuestion(chatId, question.id, context.text, context.now))
    }

    /** Claude 가 지어낸 결제 id 는 쓰지 않는다 */
    private fun onKnownPayment(context: RouteContext, decision: RouteDecision, failure: String, action: (transactionId: Long) -> AnswerOutcome): AnswerOutcome {
        val transactionId = decision.transactionId?.takeIf { it in context.knownTransactionIds } ?: return unhandled(context, decision, failure)
        return action(transactionId)
    }

    private fun findDelete(chatId: Long, context: RouteContext, decision: RouteDecision): AnswerOutcome {
        val word = decision.searchMerchant ?: return unhandled(context, decision, "찾을 가게 이름이 없음")
        val days = (decision.searchDays?.toLong() ?: RECENT_DAYS).coerceIn(1, MAX_SEARCH_DAYS)
        val found = queryService.transactions(chatId, context.now.minusDays(days)).filter { it.merchant.orEmpty().contains(word, ignoreCase = true) }
        if (found.isEmpty()) return unhandled(context, decision, "최근 ${days}일 결제 중 가게 이름에 \"$word\" 이(가) 든 결제가 없음")
        return actions.pickToDelete(listOf(word), found, matched = true)
    }

    private fun unhandled(context: RouteContext, decision: RouteDecision, failure: String?): AnswerOutcome {
        log.atWarn {
            message = "일반 글을 처리하지 못함"
            payload = listOfNotNull("routeAction" to decision.action.name, "routeReason" to decision.reason, failure?.let { "routeFailure" to it }).toMap()
        }
        return AnswerOutcome(LedgerAnswerFormats.unhandled(context, decision, failure))
    }

    companion object {
        private const val RECENT_DAYS = 30L
        private const val RECENT_PAYMENTS = 15
        private const val MAX_SEARCH_DAYS = 90L
    }
}
