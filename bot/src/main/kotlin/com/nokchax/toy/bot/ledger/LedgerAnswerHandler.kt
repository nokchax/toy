package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.bot.telegram.SendException
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.ledger.LedgerCategoryService
import com.nokchax.toy.common.ledger.LedgerItemService
import com.nokchax.toy.common.ledger.LedgerQuestionService
import com.nokchax.toy.common.ledger.PaymentInfo
import com.nokchax.toy.common.ledger.QuestionView
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.ZonedDateTime

/**
 * 명령어가 아닌 글.
 * - 답을 기다리는 질문이 있으면 답: 질문 메시지에 답장했으면 그 질문, 아니면 가장 최근에 물어본 질문.
 *   답 원문을 저장하고, 품목으로 바꾸는 건 LedgerInterpretJob 이 한다.
 * - 질문이 없으면 수동 입력 ("점심 김치찌개 9000원"): LLM 이 지출로 읽으면 결제 + 품목을 만든다.
 */
@Component
class LedgerAnswerHandler(
    private val questionService: LedgerQuestionService,
    private val itemService: LedgerItemService,
    private val categoryService: LedgerCategoryService,
    private val interpreter: AnswerInterpreter,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}

    fun handle(chatId: Long, replyToMessageId: Int?, text: String): AnswerOutcome = try {
        // 결제 메시지에 "삭제해줘" 처럼 답장하면 (질문 상태와 상관없이) 지울지 묻는다
        if (DELETE_REQUEST.containsMatchIn(text)) replyToMessageId?.let { questionService.byMessage(chatId, it) }?.let { return deleteRequest(it) }
        // 이미 답한(품목이 있는) 결제 메시지에 답장하면 품목 고치기
        replyToMessageId?.let { questionService.answeredByMessage(chatId, it) }?.let { return revise(it, text) }

        val question = questionService.answer(chatId, replyToMessageId, text, ZonedDateTime.now(clock))
        if (question == null) {
            manual(chatId, text)
        } else {
            val next = if (interpreter.enabled) "\n품목으로 정리하면 질문 메시지를 바꿔 둔다옹" else ""
            AnswerOutcome("📝 기록했다옹\n${LedgerFormats.closed(question)}$next", question)
        }
    } catch (e: BotException) {
        AnswerOutcome(e.message ?: "기록하지 못했다옹")
    }

    /** 지울지 묻는 메시지. 지우는 건 버튼(/lg delok)으로 한다 */
    private fun deleteRequest(question: QuestionView): AnswerOutcome {
        val payment = itemService.paymentItems(question.chatId, question.transactionId)
        if (payment.canceledAt != null) return AnswerOutcome("이미 지운 결제다옹", buttons = LedgerFormats.deletedButtons(payment.transactionId))
        return AnswerOutcome(LedgerFormats.deleteConfirm(payment), buttons = LedgerFormats.deleteConfirmButtons(payment.transactionId))
    }

    /** 자연어로 품목 고치기 ("마른오징어는 간식이야", "콜라는 빼줘"). 고친 뒤 결제 메시지를 바꾼다 */
    private fun revise(question: QuestionView, request: String): AnswerOutcome {
        if (!interpreter.enabled) return AnswerOutcome("말로 고치려면 Anthropic API 키가 필요하다옹. 분류는 🏷 분류 바꾸기 버튼으로 바꿀 수 있다옹")
        val chatId = question.chatId
        val current = itemService.paymentItems(chatId, question.transactionId)
        val items = try {
            interpreter.revise(current.payment, current.items, request, categoryService.choices(chatId))
        } catch (e: InterpretException) {
            log.warn { "ledger revise failed: ${e.message}" }
            return AnswerOutcome("지금은 고치지 못했다옹 (${e.message}). 잠시 뒤 다시 답장해줘라옹")
        }
        val revised = itemService.revise(chatId, question.transactionId, items)
        val text = LedgerFormats.paymentItems(revised)
        return AnswerOutcome(
            reply = "✏️ 고쳤다옹\n$text",
            answered = question,
            answeredText = text,
            answeredButtons = LedgerFormats.itemButtons(question.transactionId),
        )
    }

    private fun manual(chatId: Long, text: String): AnswerOutcome {
        if (!interpreter.enabled) return AnswerOutcome(NO_QUESTION)

        val expense = try {
            interpreter.interpretManual(text, categoryService.choices(chatId))
        } catch (e: InterpretException) {
            log.warn { "ledger manual interpret failed: ${e.message}" }
            return AnswerOutcome("지금은 읽지 못했다옹 (${e.message}). 잠시 뒤 다시 보내줘라옹")
        } ?: return AnswerOutcome(NO_QUESTION)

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
            log.warn { "ledger photo interpret failed: ${e.message}" }
            AnswerOutcome("사진을 읽지 못했다옹 (${e.message}). 글로 답해줘라옹")
        } catch (e: SendException) {
            log.warn { "ledger photo download failed: ${e.message}" }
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
        /** 결제 메시지에 답장한 글이 지워 달라는 말인지 ("삭제해줘", "지워줘", "필요 없어") */
        private val DELETE_REQUEST = Regex("""삭제|지워|지우기|필요\s*없""")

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
