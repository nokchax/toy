package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.ledger.LedgerCategoryService
import com.nokchax.toy.common.ledger.LedgerItemService
import com.nokchax.toy.common.ledger.LedgerQuestionService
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

    companion object {
        private const val NO_QUESTION = "답을 기다리는 결제가 없다옹.\n직접 적으려면 \"점심 김치찌개 9000원\" 처럼 보내고, 명령어는 /help 를 봐줘라옹"
    }
}

/** reply: 답장으로 보낼 글. answered: 답을 단 질문 (질문 메시지를 결과로 바꾸는 데 쓴다) */
data class AnswerOutcome(
    val reply: String,
    val answered: QuestionView? = null,
    val buttons: List<List<Button>> = emptyList(),
)
