package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.telegram.SendException
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.function.trimToNull
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import com.nokchax.toy.common.ledger.item.LedgerItemService
import com.nokchax.toy.common.ledger.item.NewItem
import com.nokchax.toy.common.ledger.item.PaymentInfo
import com.nokchax.toy.common.ledger.question.LedgerQuestionAnswerService
import com.nokchax.toy.common.ledger.question.QuestionView
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.time.Clock

/** 영수증 · 주문 화면 사진을 읽는다. 답할 질문(답장이면 그 질문, 아니면 최근 질문)이 있으면 그 답이고, 없으면 직접 기록이다 */
@Component
class PhotoAnswerer(
    private val interpreter: AnswerInterpreter,
    private val actions: LedgerAnswerActions,
    private val answerService: LedgerQuestionAnswerService,
    private val itemService: LedgerItemService,
    private val categoryService: LedgerCategoryService,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}

    fun answer(chatId: Long, replyToMessageId: Int?, caption: String?, download: () -> ByteArray): AnswerOutcome {
        if (!interpreter.enabled) return AnswerOutcome("사진을 읽으려면 Anthropic API 키가 필요하다옹. 글로 답해줘라옹")
        return try {
            val question = answerService.target(chatId, replyToMessageId)
            val jpeg = download()
            val categories = categoryService.choices(chatId)
            if (question == null) recordManual(chatId, replyToMessageId, jpeg, caption, categories) else answerQuestion(question, jpeg, caption, categories)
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

    private fun answerQuestion(question: QuestionView, jpeg: ByteArray, caption: String?, categories: List<Category>): AnswerOutcome {
        val payment = PaymentInfo(question.merchant, question.amount, question.currency, question.paidAt, question.paymentMethod)
        val items = interpreter.interpretImage(payment, jpeg, caption, categories)
        val now = clock.now()
        val text = answerText(caption, items)
        val answered = answerService.answerQuestion(question.chatId, question.id, text, now)
        val saved = itemService.saveInterpretation(question.id, items, now)
        return AnswerOutcome(
            reply = "📷 사진에서 품목 ${saved.size}개를 읽었다옹. 질문 메시지를 바꿔 뒀다옹",
            answered = answered,
            answeredText = LedgerFormats.interpreted(payment, text, saved),
            answeredButtons = LedgerFormats.itemButtons(question.transactionId),
        )
    }

    private fun answerText(caption: String?, items: List<NewItem>): String {
        val names = items.joinToString(", ") { it.name }.ifEmpty { "사진" }
        return listOfNotNull(caption.trimToNull(), "📷 $names").joinToString(" · ")
    }

    private fun recordManual(chatId: Long, replyToMessageId: Int?, jpeg: ByteArray, caption: String?, categories: List<Category>): AnswerOutcome {
        val expense = interpreter.interpretManualImage(jpeg, caption, categories) ?: return notRecorded(replyToMessageId)
        return actions.record(chatId, expense, "📷 사진으로 직접 기록했다옹")
    }

    private fun notRecorded(replyToMessageId: Int?) = AnswerOutcome(if (replyToMessageId == null) NO_QUESTION else REPLIED_TO_OTHER)

    companion object {
        private const val NO_QUESTION = "답을 기다리는 결제가 없고, 영수증 · 주문 화면으로도 읽지 못했다옹"
        private const val REPLIED_TO_OTHER = "답장한 메시지는 질문이 아니라서 답으로 기록하지 않았고, 영수증 · 주문 화면으로도 읽지 못했다옹"
    }
}
