package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.bot.habit.HabitFormats
import com.nokchax.toy.bot.telegram.SendException
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.ChatDirection
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.habit.HabitService
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import com.nokchax.toy.common.ledger.chat.ChatLine
import com.nokchax.toy.common.ledger.chat.LedgerChatService
import com.nokchax.toy.common.ledger.item.LedgerItemService
import com.nokchax.toy.common.ledger.item.PaymentInfo
import com.nokchax.toy.common.ledger.query.LedgerQueryService
import com.nokchax.toy.common.ledger.question.LedgerQuestionService
import com.nokchax.toy.common.ledger.question.QuestionView
import com.nokchax.toy.common.ledger.summary.LedgerSummaryService
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@Component
class LedgerAnswerHandler(
    private val questionService: LedgerQuestionService,
    private val itemService: LedgerItemService,
    private val categoryService: LedgerCategoryService,
    private val queryService: LedgerQueryService,
    private val summaryService: LedgerSummaryService,
    private val chatService: LedgerChatService,
    private val interpreter: AnswerInterpreter,
    private val router: MessageRouter,
    private val agent: ClaudeAgent,
    private val habitService: HabitService,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}

    fun handle(chatId: Long, replyToMessageId: Int?, text: String): AnswerOutcome = try {
        habitReply(chatId, replyToMessageId, text)
            ?: agentOutcome(chatId, replyToMessageId, text)
            ?: (if (router.enabled) routed(chatId, replyToMessageId, text) else null)
            ?: byRules(chatId, replyToMessageId, text)
    } catch (e: BotException) {
        AnswerOutcome(e.message ?: "기록하지 못했다옹")
    }

    private fun habitReply(chatId: Long, replyToMessageId: Int?, text: String): AnswerOutcome? = replyToMessageId
        ?.let { habitService.replyToReminder(chatId, it, text, ZonedDateTime.now(clock)) }
        ?.let { AnswerOutcome(HabitFormats.checked(it)) }

    private fun agentOutcome(chatId: Long, replyToMessageId: Int?, text: String): AnswerOutcome? {
        if (!agent.enabled) return null
        val reply = agent.chat(chatId, agentMessage(chatId, replyToMessageId, text)) ?: return null
        return fromAgent(chatId, reply)
    }

    fun confirmAgent(chatId: Long, confirmId: String, approve: Boolean): AnswerOutcome {
        val reply = agent.confirm(chatId, confirmId, approve) ?: return AnswerOutcome("확인을 넘기지 못했다옹 (claude-agent 에 닿지 않음). 다시 말해줘라옹")
        return fromAgent(chatId, reply)
    }

    internal fun agentMessage(chatId: Long, replyToMessageId: Int?, text: String): String = buildString {
        appendLine("[지금] ${ZonedDateTime.now(clock).format(AGENT_TIME)}")
        replyToMessageId?.let { id ->
            val question = questionService.byMessage(chatId, id)
            val line = chatService.botMessage(chatId, id)
            val transactionId = question?.transactionId ?: line?.transactionId
            val ids = listOfNotNull(question?.let { "질문 #${it.id}" }, transactionId?.let { "결제 #$it" }).joinToString(" · ")
            val shown = (line?.text ?: question?.let { LedgerFormats.closed(it) } ?: "(기록에 없는 메시지)").replace("\n", " / ").take(AGENT_REPLY_LENGTH)
            appendLine("[답장한 봇 메시지] ${if (ids.isEmpty()) "" else "($ids) "}$shown")
        }
        if (replyToMessageId == null) {
            questionService.openQuestions(chatId).filter { it.status == LedgerQuestionStatus.ASKED }.take(AGENT_OPEN_QUESTIONS).forEach {
                appendLine("[답을 기다리는 질문] 질문 #${it.id} · 결제 #${it.transactionId} · ${it.paidAt.format(LedgerFormats.TIME)} ${LedgerFormats.payment(it)}")
            }
        }
        append("[글] $text")
    }

    private fun fromAgent(chatId: Long, reply: AgentReply): AnswerOutcome = if (reply.status == "confirm" && reply.confirmId != null) {
        AnswerOutcome(LedgerFormats.agentConfirm(reply.tool ?: "?", describe(chatId, reply.input.orEmpty())), buttons = LedgerFormats.agentConfirmButtons(reply.confirmId))
    } else {
        AnswerOutcome(reply.text.orEmpty().ifBlank { "(답이 비어 있다옹)" })
    }

    private fun describe(chatId: Long, input: Map<String, Any?>): String {
        val transactionId = (input["transactionId"] as? Number)?.toLong()
        val payment = transactionId?.let { id -> runCatching { LedgerFormats.paymentItems(itemService.paymentItems(chatId, id)) }.getOrNull() }
        val rest = input.filterKeys { it != "transactionId" || payment == null }.entries.joinToString(", ") { (k, v) -> "$k=$v" }
        return listOfNotNull(payment?.let { "결제 #$transactionId $it" }, rest.ifEmpty { null }).joinToString("\n")
    }

    private fun routed(chatId: Long, replyToMessageId: Int?, text: String): AnswerOutcome? {
        val context = routeContext(chatId, replyToMessageId, text)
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
        return withLogFields(LogFields.TRANSACTION_ID to decision.transactionId, LogFields.QUESTION_ID to decision.questionId) {
            execute(chatId, text, context, decision)
        }
    }

    internal fun routeContext(chatId: Long, replyToMessageId: Int?, text: String): RouteContext {
        val now = ZonedDateTime.now(clock)
        val replyTo = replyToMessageId?.let { id ->
            chatService.botMessage(chatId, id)
                ?: questionService.byMessage(chatId, id)?.let { ChatLine(ChatDirection.OUT, LedgerFormats.closed(it), id, null, it.transactionId, it.paidAt) }
        }
        val conversation = chatService.recent(chatId).let { lines -> if (lines.lastOrNull()?.let { it.direction == ChatDirection.IN && it.text == text } == true) lines.dropLast(1) else lines }
        return RouteContext(
            text = text,
            now = now,
            replyTo = replyTo,
            openQuestions = questionService.openQuestions(chatId),
            recentPayments = queryService.transactions(chatId, now.minusDays(PICK_DAYS)).take(RECENT_PAYMENTS),
            conversation = conversation,
        )
    }

    private fun execute(chatId: Long, text: String, context: RouteContext, decision: RouteDecision): AnswerOutcome = when (decision.action) {
        RouteAction.ANSWER -> context.openQuestions.find { it.id == decision.questionId }?.let { answered(questionService.answerQuestion(chatId, it.id, text, context.now)) }
            ?: unhandled(context, decision, "답할 질문 ${decision.questionId?.let { "#$it" } ?: ""}을(를) 답을 기다리는 질문에서 찾지 못함")

        RouteAction.REVISE -> knownTransaction(context, decision)?.let { revise(chatId, it, text) }
            ?: unhandled(context, decision, "고칠 결제를 정하지 못함")

        RouteAction.DELETE -> knownTransaction(context, decision)?.let { deleteRequest(chatId, it) }
            ?: unhandled(context, decision, "지울 결제를 정하지 못함")

        RouteAction.FIND_DELETE -> findDelete(chatId, context, decision)

        RouteAction.MANUAL -> manual(chatId, text) { unhandled(context, decision, "지출로 읽지 못함 (금액이나 가게를 찾지 못함)") }

        RouteAction.SUMMARY -> AnswerOutcome(LedgerSummaryFormats.overview(summaryService.overview(chatId, context.now)))

        RouteAction.UNCLEAR -> unhandled(context, decision, null)
    }

    private fun knownTransaction(context: RouteContext, decision: RouteDecision): Long? = decision.transactionId?.takeIf { it in context.knownTransactionIds }

    private fun findDelete(chatId: Long, context: RouteContext, decision: RouteDecision): AnswerOutcome {
        val days = (decision.searchDays ?: PICK_DAYS.toInt()).coerceIn(1, MAX_SEARCH_DAYS)
        val word = decision.searchMerchant ?: return unhandled(context, decision, "찾을 가게 이름이 없음")
        val found = queryService.transactions(chatId, context.now.minusDays(days.toLong())).filter { (it.merchant ?: "").contains(word, ignoreCase = true) }
        if (found.isEmpty()) return unhandled(context, decision, "최근 ${days}일 결제 중 가게 이름에 \"$word\" 이(가) 든 결제가 없음")
        return AnswerOutcome(LedgerFormats.deletePicker(listOf(word), matched = true), buttons = LedgerFormats.deletePickerButtons(found.take(PICK_COUNT)))
    }

    private fun unhandled(context: RouteContext, decision: RouteDecision, failure: String?): AnswerOutcome {
        log.atWarn {
            message = "일반 글을 처리하지 못함"
            payload = listOfNotNull("routeAction" to decision.action.name, "routeReason" to decision.reason, failure?.let { "routeFailure" to it }).toMap()
        }
        return AnswerOutcome(LedgerFormats.unhandled(context, decision, failure))
    }

    private fun byRules(chatId: Long, replyToMessageId: Int?, text: String): AnswerOutcome {
        if (DELETE_REQUEST.containsMatchIn(text)) {
            val question = replyToMessageId?.let { questionService.byMessage(chatId, it) }
            return if (question != null) deleteRequest(question.chatId, question.transactionId) else deletePicker(chatId, text)
        }
        replyToMessageId?.let { questionService.answeredByMessage(chatId, it) }?.let { return revise(chatId, it.transactionId, text) }

        val question = questionService.answer(chatId, replyToMessageId, text, ZonedDateTime.now(clock))
        return if (question == null) manual(chatId, text) { AnswerOutcome(NO_QUESTION) } else answered(question)
    }

    private fun answered(question: QuestionView): AnswerOutcome {
        val next = if (interpreter.enabled) "\n품목으로 정리하면 질문 메시지를 바꿔 둔다옹" else ""
        return AnswerOutcome("📝 기록했다옹\n${LedgerFormats.closed(question)}$next", question)
    }

    private fun deleteRequest(chatId: Long, transactionId: Long): AnswerOutcome {
        val payment = itemService.paymentItems(chatId, transactionId)
        return AnswerOutcome(LedgerFormats.deleteConfirm(payment), buttons = LedgerFormats.deleteConfirmButtons(payment.transactionId))
    }

    private fun deletePicker(chatId: Long, text: String): AnswerOutcome {
        val recent = queryService.transactions(chatId, ZonedDateTime.now(clock).minusDays(PICK_DAYS))
        if (recent.isEmpty()) return AnswerOutcome("최근 ${PICK_DAYS}일 안에 지울 결제가 없다옹")
        val words = deleteWords(text)
        val matched = recent.filter { payment ->
            val merchant = payment.merchant ?: ""
            words.any { merchant.contains(it, ignoreCase = true) || (merchant.length >= 2 && it.contains(merchant, ignoreCase = true)) }
        }
        val shown = matched.ifEmpty { recent }.take(PICK_COUNT)
        return AnswerOutcome(LedgerFormats.deletePicker(words, matched.isNotEmpty()), buttons = LedgerFormats.deletePickerButtons(shown))
    }

    private fun revise(chatId: Long, transactionId: Long, request: String): AnswerOutcome {
        if (!interpreter.enabled) return AnswerOutcome("말로 고치려면 Anthropic API 키가 필요하다옹. 분류는 🏷 분류 바꾸기 버튼으로 바꿀 수 있다옹")
        val current = itemService.paymentItems(chatId, transactionId)
        val items = try {
            interpreter.revise(current.payment, current.items, request, categoryService.choices(chatId))
        } catch (e: InterpretException) {
            log.warn { "품목 고치기 실패: ${e.message}" }
            return AnswerOutcome("지금은 고치지 못했다옹 (${e.message}). 잠시 뒤 다시 답장해줘라옹")
        }
        val revised = itemService.revise(chatId, transactionId, items)
        val text = LedgerFormats.paymentItems(revised)
        return AnswerOutcome(
            reply = "✏️ 고쳤다옹\n$text",
            answered = questionService.byTransaction(chatId, transactionId),
            answeredText = text,
            answeredButtons = LedgerFormats.itemButtons(transactionId),
        )
    }

    fun addManual(chatId: Long, text: String): AnswerOutcome = manual(chatId, text) {
        AnswerOutcome(
            if (interpreter.enabled) "지출로 읽지 못했다옹. 가게 · 금액을 함께 적어줘라옹 (예: /lg add 점심 김치찌개 9000원)" else "직접 기록을 읽으려면 Anthropic API 키가 필요하다옹",
        )
    }

    private fun manual(chatId: Long, text: String, notExpense: () -> AnswerOutcome): AnswerOutcome {
        if (!interpreter.enabled) return notExpense()

        val expense = try {
            interpreter.interpretManual(text, categoryService.choices(chatId))
        } catch (e: InterpretException) {
            log.warn { "직접 기록 해석 실패: ${e.message}" }
            return AnswerOutcome("지금은 읽지 못했다옹 (${e.message}). 잠시 뒤 다시 보내줘라옹")
        } ?: return notExpense()

        return record(chatId, expense, "📝 직접 기록했다옹")
    }

    private fun record(chatId: Long, expense: ManualExpense, done: String): AnswerOutcome {
        val result = itemService.createManual(chatId, expense.merchant, expense.amount, expense.items, ZonedDateTime.now(clock))
        return AnswerOutcome("$done\n${LedgerFormats.manual(result)}", buttons = LedgerFormats.itemButtons(result.transactionId))
    }

    fun handlePhoto(chatId: Long, replyToMessageId: Int?, caption: String?, download: () -> ByteArray): AnswerOutcome {
        if (!interpreter.enabled) return AnswerOutcome("사진을 읽으려면 Anthropic API 키가 필요하다옹. 글로 답해줘라옹")
        return try {
            val question = questionService.target(chatId, replyToMessageId)
            val jpeg = download()
            val categories = categoryService.choices(chatId)
            if (question == null) manualPhoto(chatId, jpeg, caption, categories) else answerPhoto(question, jpeg, caption, categories)
        } catch (e: BotException) {
            AnswerOutcome(e.message ?: "기록하지 못했다옹")
        } catch (e: InterpretException) {
            log.warn { "사진 해석 실패: ${e.message}" }
            AnswerOutcome("사진을 읽지 못했다옹 (${e.message}). 글로 답해줘라옹")
        } catch (e: SendException) {
            log.warn { "사진 받기 실패: ${e.message}" }
            AnswerOutcome("사진을 받지 못했다옹. 다시 보내줘라옹")
        }
    }

    private fun answerPhoto(question: QuestionView, jpeg: ByteArray, caption: String?, categories: List<Category>): AnswerOutcome {
        val payment = PaymentInfo(question.merchant, question.amount, question.currency, question.paidAt, question.paymentMethod)
        val items = interpreter.interpretImage(payment, jpeg, caption, categories)
        val now = ZonedDateTime.now(clock)
        val text = listOfNotNull(caption?.trim()?.ifEmpty { null }, "📷 ${items.joinToString(", ") { it.name }.ifEmpty { "사진" }}").joinToString(" · ")
        val answered = questionService.answerQuestion(question.chatId, question.id, text, now)
        val saved = itemService.saveInterpretation(question.id, items, now)
        return AnswerOutcome(
            reply = "📷 사진에서 품목 ${saved.size}개를 읽었다옹. 질문 메시지를 바꿔 뒀다옹",
            answered = answered,
            answeredText = LedgerFormats.interpreted(payment, text, saved),
            answeredButtons = LedgerFormats.itemButtons(question.transactionId),
        )
    }

    private fun manualPhoto(chatId: Long, jpeg: ByteArray, caption: String?, categories: List<Category>): AnswerOutcome {
        val expense = interpreter.interpretManualImage(jpeg, caption, categories)
            ?: return AnswerOutcome("답을 기다리는 결제가 없고, 영수증 · 주문 화면으로도 읽지 못했다옹")
        return record(chatId, expense, "📷 사진으로 직접 기록했다옹")
    }

    companion object {
        private val DELETE_REQUEST = Regex("""삭제|지워|지우기|필요\s*없""")
        private const val PICK_DAYS = 30L
        private const val PICK_COUNT = 5
        private const val RECENT_PAYMENTS = 15
        private const val MAX_SEARCH_DAYS = 90
        private val AGENT_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd(E) HH:mm", Locale.KOREAN)
        private const val AGENT_REPLY_LENGTH = 300
        private const val AGENT_OPEN_QUESTIONS = 3
        private val WORD = Regex("""[가-힣A-Za-z0-9]+""")
        private val PARTICLE = Regex("""(은|는|을|를|도|만|의|에서|에|으로|로)$""")
        private val NOT_MERCHANT = setOf("결제", "내역", "결제내역", "취소", "아예", "그거", "이거", "저거", "해줘", "싶어", "보이고", "있는데", "있어", "정말", "그냥", "하고", "이건", "이거는")

        internal fun deleteWords(text: String): List<String> = WORD.findAll(text)
            .map { PARTICLE.replace(it.value, "") }
            .filter { it.length >= 2 && it !in NOT_MERCHANT && !DELETE_REQUEST.containsMatchIn(it) }
            .distinct()
            .toList()

        private const val NO_QUESTION = "답을 기다리는 결제가 없다옹.\n" +
            "직접 적으려면 \"점심 김치찌개 9000원\" 처럼 보내고, 이미 기록한 결제를 고치려면 그 결제 메시지에 답장해줘라옹 (예: 마른오징어는 간식이야).\n" +
            "명령어는 /help 를 봐줘라옹"
    }
}

data class AnswerOutcome(
    val reply: String,
    val answered: QuestionView? = null,
    val buttons: List<List<Button>> = emptyList(),
    val answeredText: String? = null,
    val answeredButtons: List<List<Button>> = emptyList(),
)
