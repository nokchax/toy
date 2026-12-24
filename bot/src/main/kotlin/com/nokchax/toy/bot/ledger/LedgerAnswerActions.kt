package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import com.nokchax.toy.common.ledger.item.LedgerItemService
import com.nokchax.toy.common.ledger.item.LedgerManualPaymentService
import com.nokchax.toy.common.ledger.query.TransactionView
import com.nokchax.toy.common.ledger.question.LedgerQuestionQueryService
import com.nokchax.toy.common.ledger.question.QuestionView
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.time.Clock

/** 글을 읽고 하는 일. 처리 방법을 Claude 가 고르든 규칙이 고르든 같다 */
@Component
class LedgerAnswerActions(
    private val questionQueryService: LedgerQuestionQueryService,
    private val itemService: LedgerItemService,
    private val manualPaymentService: LedgerManualPaymentService,
    private val categoryService: LedgerCategoryService,
    private val interpreter: AnswerInterpreter,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}

    fun answered(question: QuestionView): AnswerOutcome {
        val next = if (interpreter.enabled) "\n품목으로 정리하면 질문 메시지를 바꿔 둔다옹" else ""
        return AnswerOutcome("📝 기록했다옹\n${LedgerFormats.closed(question)}$next", question)
    }

    fun confirmDelete(chatId: Long, transactionId: Long): AnswerOutcome {
        val payment = itemService.paymentItems(chatId, transactionId)
        return AnswerOutcome(LedgerFormats.deleteConfirm(payment), buttons = LedgerFormats.deleteConfirmButtons(payment.transactionId))
    }

    fun pickToDelete(words: List<String>, payments: List<TransactionView>, matched: Boolean) = AnswerOutcome(
        LedgerAnswerFormats.deletePicker(words, matched),
        buttons = LedgerAnswerFormats.deletePickerButtons(payments.take(PICK_COUNT)),
    )

    fun revise(chatId: Long, transactionId: Long, request: String): AnswerOutcome {
        if (!interpreter.enabled) return AnswerOutcome("말로 고치려면 Anthropic API 키가 필요하다옹. 분류는 🏷 분류 바꾸기 버튼으로 바꿀 수 있다옹")
        val current = itemService.paymentItems(chatId, transactionId)
        val items = try {
            interpreter.revise(current.payment, current.items, request, categoryService.choices(chatId))
        } catch (e: InterpretException) {
            log.warn { "품목 고치기 실패: ${e.message}" }
            return AnswerOutcome("지금은 고치지 못했다옹 (${e.message}). 잠시 뒤 다시 답장해줘라옹")
        }
        val text = LedgerFormats.paymentItems(itemService.revise(chatId, transactionId, items))
        return AnswerOutcome(
            reply = "✏️ 고쳤다옹\n$text",
            answered = questionQueryService.byTransaction(chatId, transactionId),
            answeredText = text,
            answeredButtons = LedgerFormats.itemButtons(transactionId),
        )
    }

    /** `/lg add`: 지출로 읽지 못하면 그렇다고 답한다 */
    fun recordManual(chatId: Long, text: String): AnswerOutcome = recordManual(chatId, text) {
        AnswerOutcome(
            if (interpreter.enabled) "지출로 읽지 못했다옹. 가게 · 금액을 함께 적어줘라옹 (예: /lg add 점심 김치찌개 9000원)" else "직접 기록을 읽으려면 Anthropic API 키가 필요하다옹",
        )
    }

    fun recordManual(chatId: Long, text: String, notExpense: () -> AnswerOutcome): AnswerOutcome {
        if (!interpreter.enabled) return notExpense()

        val expense = try {
            interpreter.interpretManual(text, categoryService.choices(chatId))
        } catch (e: InterpretException) {
            log.warn { "직접 기록 해석 실패: ${e.message}" }
            return AnswerOutcome("지금은 읽지 못했다옹 (${e.message}). 잠시 뒤 다시 보내줘라옹")
        }
        return if (expense == null) notExpense() else record(chatId, expense, "📝 직접 기록했다옹")
    }

    fun record(chatId: Long, expense: ManualExpense, done: String): AnswerOutcome {
        val result = manualPaymentService.create(chatId, expense.merchant, expense.amount, expense.items, clock.now())
        return AnswerOutcome("$done\n${LedgerFormats.manual(result)}", buttons = LedgerFormats.itemButtons(result.transactionId))
    }

    companion object {
        private const val PICK_COUNT = 5
    }
}
