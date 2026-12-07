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

/**
 * 명령어가 아닌 글 · 사진.
 *
 * 글은 먼저 Claude(MessageRouter)가 처리 방법을 고른다: 질문의 답 · 품목 고치기 · 지우기 · 직접 기록 · 합계 보기 · 알 수 없음.
 * 판단에는 답장한 메시지, 답을 기다리는 질문, 최근 결제, 최근 대화를 넘긴다 ("방금 것" 을 알 수 있게).
 * 실행은 여기서 하고, Claude 가 고른 id 는 넘긴 목록에 있는 것만 쓴다. 지우기는 확인 버튼을 한 번 더 거친다.
 * 처리하지 못하면 요청 · 살펴본 것 · 판단 · 결과를 정리해 답한다.
 *
 * 키가 없거나 Claude 호출이 실패하면 규칙으로 처리한다 (byRules):
 * 지워 달라는 말 → 답장한 결제 · 가게 이름으로 고르기, 품목이 있는 결제 메시지에 답장 → 고치기, 기다리는 질문 → 답, 그 밖 → 직접 기록.
 */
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

    /** 습관 알림에 답장: 코멘트로 달고 (안 했으면 완료로). 습관 알림이 아니면 null */
    private fun habitReply(chatId: Long, replyToMessageId: Int?, text: String): AnswerOutcome? = replyToMessageId
        ?.let { habitService.replyToReminder(chatId, it, text, ZonedDateTime.now(clock)) }
        ?.let { AnswerOutcome(HabitFormats.checked(it)) }

    /** 상주 Claude Code 세션(claude-agent)에 맡긴다. 쓸 수 없으면 null (API 라우터 → 규칙으로 처리) */
    private fun agentOutcome(chatId: Long, replyToMessageId: Int?, text: String): AnswerOutcome? {
        if (!agent.enabled) return null
        val reply = agent.chat(chatId, agentMessage(chatId, replyToMessageId, text)) ?: return null
        return fromAgent(chatId, reply)
    }

    /** 사람이 ▶ 실행 / ✋ 그만 을 누름 (/lg agentok · agentno) */
    fun confirmAgent(chatId: Long, confirmId: String, approve: Boolean): AnswerOutcome {
        val reply = agent.confirm(chatId, confirmId, approve) ?: return AnswerOutcome("확인을 넘기지 못했다옹 (claude-agent 에 닿지 않음). 다시 말해줘라옹")
        return fromAgent(chatId, reply)
    }

    /** 세션에 넘기는 글: 지금 시각, 답장한 봇 메시지(질문 · 결제 id 포함), 사람이 쓴 글 */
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
        // 답장 없이 "기름값" 처럼 보낸 답도 질문을 조회하지 않고 알아보게 지금 답을 기다리는 질문을 함께 넘긴다
        if (replyToMessageId == null) {
            questionService.openQuestions(chatId).filter { it.status == LedgerQuestionStatus.ASKED }.take(AGENT_OPEN_QUESTIONS).forEach {
                appendLine("[답을 기다리는 질문] 질문 #${it.id} · 결제 #${it.transactionId} · ${it.paidAt.format(AGENT_PAID_AT)} ${LedgerFormats.payment(it)}")
            }
        }
        append("[글] $text")
    }

    private fun fromAgent(chatId: Long, reply: AgentReply): AnswerOutcome = if (reply.status == "confirm" && reply.confirmId != null) {
        AnswerOutcome(LedgerFormats.agentConfirm(reply.tool ?: "?", describe(chatId, reply.input.orEmpty())), buttons = LedgerFormats.agentConfirmButtons(reply.confirmId))
    } else {
        AnswerOutcome(reply.text.orEmpty().ifBlank { "(답이 비어 있다옹)" })
    }

    /** 확인 메시지에 보여 줄 대상: 결제면 가게 · 금액, 그 밖에는 인자 그대로 */
    private fun describe(chatId: Long, input: Map<String, Any?>): String {
        val transactionId = (input["transactionId"] as? Number)?.toLong()
        val payment = transactionId?.let { id -> runCatching { LedgerFormats.paymentItems(itemService.paymentItems(chatId, id)) }.getOrNull() }
        val rest = input.filterKeys { it != "transactionId" || payment == null }.entries.joinToString(", ") { (k, v) -> "$k=$v" }
        return listOfNotNull(payment?.let { "결제 #$transactionId $it" }, rest.ifEmpty { null }).joinToString("\n")
    }

    /** Claude 가 처리 방법을 고르고 여기서 실행한다. Claude 를 부르지 못하면 null (규칙으로 처리) */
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
        // 답장한 메시지: 대화 기록에 있으면 그것, 없으면(기록 전 메시지) 질문 메시지로 찾는다
        val replyTo = replyToMessageId?.let { id ->
            chatService.botMessage(chatId, id)
                ?: questionService.byMessage(chatId, id)?.let { ChatLine(ChatDirection.OUT, LedgerFormats.closed(it), id, null, it.transactionId, it.paidAt) }
        }
        // 방금 받은 이 글은 <message> 로 따로 넘기므로 대화에서 뺀다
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
        RouteAction.ANSWER -> {
            val question = context.openQuestions.find { it.id == decision.questionId }
            if (question == null) {
                unhandled(context, decision, "답할 질문 ${decision.questionId?.let { "#$it" } ?: ""}을(를) 답을 기다리는 질문에서 찾지 못함")
            } else {
                answered(questionService.answerQuestion(chatId, question.id, text, context.now))
            }
        }

        RouteAction.REVISE -> knownTransaction(context, decision)?.let { revise(chatId, it, text) }
            ?: unhandled(context, decision, "고칠 결제를 정하지 못함")

        RouteAction.DELETE -> knownTransaction(context, decision)?.let { deleteRequest(chatId, it) }
            ?: unhandled(context, decision, "지울 결제를 정하지 못함")

        RouteAction.FIND_DELETE -> findDelete(chatId, context, decision)

        RouteAction.MANUAL -> manual(chatId, text) { unhandled(context, decision, "지출로 읽지 못함 (금액이나 가게를 찾지 못함)") }

        RouteAction.SUMMARY -> AnswerOutcome(LedgerSummaryFormats.overview(summaryService.overview(chatId, context.now)))

        RouteAction.UNCLEAR -> unhandled(context, decision, null)
    }

    /** Claude 가 고른 결제가 넘긴 목록에 있을 때만 쓴다 (지어낸 id 막기) */
    private fun knownTransaction(context: RouteContext, decision: RouteDecision): Long? = decision.transactionId?.takeIf { it in context.knownTransactionIds }

    /** 지워 달라는데 결제를 하나로 정하지 못했을 때: 가게 이름 단어로 찾아 버튼으로 */
    private fun findDelete(chatId: Long, context: RouteContext, decision: RouteDecision): AnswerOutcome {
        val days = (decision.searchDays ?: PICK_DAYS.toInt()).coerceIn(1, MAX_SEARCH_DAYS)
        val word = decision.searchMerchant ?: return unhandled(context, decision, "찾을 가게 이름이 없음")
        val found = queryService.transactions(chatId, context.now.minusDays(days.toLong())).filter { (it.merchant ?: "").contains(word, ignoreCase = true) }
        if (found.isEmpty()) return unhandled(context, decision, "최근 ${days}일 결제 중 가게 이름에 \"$word\" 이(가) 든 결제가 없음")
        return AnswerOutcome(LedgerFormats.deletePicker(listOf(word), matched = true), buttons = LedgerFormats.deletePickerButtons(found.take(PICK_COUNT)))
    }

    /** 처리하지 못함: 요청 · 살펴본 것 · 판단 · 결과를 정리해 답하고, 개선할 수 있게 로그로 남긴다 */
    private fun unhandled(context: RouteContext, decision: RouteDecision, failure: String?): AnswerOutcome {
        log.atWarn {
            message = "일반 글을 처리하지 못함"
            payload = listOfNotNull("routeAction" to decision.action.name, "routeReason" to decision.reason, failure?.let { "routeFailure" to it }).toMap()
        }
        return AnswerOutcome(LedgerFormats.unhandled(context, decision, failure))
    }

    /** 규칙으로 처리 (Claude 를 쓸 수 없을 때) */
    private fun byRules(chatId: Long, replyToMessageId: Int?, text: String): AnswerOutcome {
        // "삭제해줘" · "지워줘": 결제 메시지에 답장했으면 (질문 상태와 상관없이) 그 결제를, 아니면 말에 든 가게 이름으로 결제를 골라 지울지 묻는다
        if (DELETE_REQUEST.containsMatchIn(text)) {
            val question = replyToMessageId?.let { questionService.byMessage(chatId, it) }
            return if (question != null) deleteRequest(question.chatId, question.transactionId) else deletePicker(chatId, text)
        }
        // 이미 답한(품목이 있는) 결제 메시지에 답장하면 품목 고치기
        replyToMessageId?.let { questionService.answeredByMessage(chatId, it) }?.let { return revise(chatId, it.transactionId, text) }

        val question = questionService.answer(chatId, replyToMessageId, text, ZonedDateTime.now(clock))
        return if (question == null) manual(chatId, text) { AnswerOutcome(NO_QUESTION) } else answered(question)
    }

    private fun answered(question: QuestionView): AnswerOutcome {
        val next = if (interpreter.enabled) "\n품목으로 정리하면 질문 메시지를 바꿔 둔다옹" else ""
        return AnswerOutcome("📝 기록했다옹\n${LedgerFormats.closed(question)}$next", question)
    }

    /** 지울지 묻는 메시지. 지우는 건 버튼(/lg delok)으로 한다 */
    private fun deleteRequest(chatId: Long, transactionId: Long): AnswerOutcome {
        val payment = itemService.paymentItems(chatId, transactionId)
        return AnswerOutcome(LedgerFormats.deleteConfirm(payment), buttons = LedgerFormats.deleteConfirmButtons(payment.transactionId))
    }

    /** 최근 30일 결제 중 말에 든 단어가 가게 이름에 들어간 것 (없으면 최근 결제). 고르면 /lg del 로 한 번 더 묻는다 */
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

    /** 자연어로 품목 고치기 ("마른오징어는 간식이야", "콜라는 빼줘"). 질문 메시지가 있으면 그 메시지도 바꾼다 */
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

    /** /lg add: 글을 직접 기록으로만 읽는다 (질문의 답 · 다른 처리로 보내지 않는다) */
    fun addManual(chatId: Long, text: String): AnswerOutcome = manual(chatId, text) {
        AnswerOutcome(
            if (interpreter.enabled) "지출로 읽지 못했다옹. 가게 · 금액을 함께 적어줘라옹 (예: /lg add 점심 김치찌개 9000원)" else "직접 기록을 읽으려면 Anthropic API 키가 필요하다옹",
        )
    }

    /** 직접 기록. 지출로 읽지 못하면 notExpense 의 답 */
    private fun manual(chatId: Long, text: String, notExpense: () -> AnswerOutcome): AnswerOutcome {
        if (!interpreter.enabled) return notExpense()

        val expense = try {
            interpreter.interpretManual(text, categoryService.choices(chatId))
        } catch (e: InterpretException) {
            log.warn { "직접 기록 해석 실패: ${e.message}" }
            return AnswerOutcome("지금은 읽지 못했다옹 (${e.message}). 잠시 뒤 다시 보내줘라옹")
        } ?: return notExpense()

        val result = itemService.createManual(chatId, expense.merchant, expense.amount, expense.items, ZonedDateTime.now(clock))
        return AnswerOutcome("📝 직접 기록했다옹\n${LedgerFormats.manual(result)}", buttons = LedgerFormats.itemButtons(result.transactionId))
    }

    /**
     * 사진 (영수증 · 주문 화면). 글 답과 같은 기준으로 질문을 고르고, 바로 읽어서 답과 품목을 함께 저장한다.
     * 질문이 없으면 수동 입력으로 본다. 사진은 저장하지 않는다. download 는 질문 · 키를 확인한 뒤에만 부른다.
     */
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
        // 답 원문 대신 읽은 품목 이름을 남긴다 (같은 가게 다음 질문의 선택지로도 쓰인다)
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
        val result = itemService.createManual(chatId, expense.merchant, expense.amount, expense.items, ZonedDateTime.now(clock))
        return AnswerOutcome("📷 사진으로 직접 기록했다옹\n${LedgerFormats.manual(result)}", buttons = LedgerFormats.itemButtons(result.transactionId))
    }

    companion object {
        /** 지워 달라는 말인지 ("삭제해줘", "지워줘", "필요 없어"). 규칙으로 처리할 때만 쓴다 */
        private val DELETE_REQUEST = Regex("""삭제|지워|지우기|필요\s*없""")
        private const val PICK_DAYS = 30L
        private const val PICK_COUNT = 5

        /** Claude 에 넘기는 최근 결제 수 */
        private const val RECENT_PAYMENTS = 15
        private const val MAX_SEARCH_DAYS = 90

        /** 요일도 넘긴다 ("다음 주 금요일" 같은 일정 날짜를 셈할 때) */
        private val AGENT_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd(E) HH:mm", Locale.KOREAN)
        private const val AGENT_REPLY_LENGTH = 300

        /** 답장 없이 보낸 글에 함께 넘기는 답을 기다리는 질문 수 (최근 것부터) */
        private const val AGENT_OPEN_QUESTIONS = 3
        private val AGENT_PAID_AT = DateTimeFormatter.ofPattern("MM-dd HH:mm")
        private val WORD = Regex("""[가-힣A-Za-z0-9]+""")

        /** 끝에 붙은 조사 (정산서는 → 정산서) */
        private val PARTICLE = Regex("""(은|는|을|를|도|만|의|에서|에|으로|로)$""")

        /** 가게 이름을 찾을 때 뺄 말 */
        private val NOT_MERCHANT = setOf("결제", "내역", "결제내역", "취소", "아예", "그거", "이거", "저거", "해줘", "싶어", "보이고", "있는데", "있어", "정말", "그냥", "하고", "이건", "이거는")

        /** "정산서는 결제 내역에서 취소로 보이고 있는데 아예 삭제하고 싶어" → [정산서] */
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

/**
 * reply: 답장으로 보낼 글 (buttons 는 그 아래 버튼).
 * answered: 답을 단 질문. 질문 메시지를 answeredText (없으면 closed) 로 바꾼다.
 */
data class AnswerOutcome(
    val reply: String,
    val answered: QuestionView? = null,
    val buttons: List<List<Button>> = emptyList(),
    val answeredText: String? = null,
    val answeredButtons: List<List<Button>> = emptyList(),
)
