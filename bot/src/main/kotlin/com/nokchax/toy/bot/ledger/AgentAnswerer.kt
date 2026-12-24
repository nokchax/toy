package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.ledger.chat.LedgerChatService
import com.nokchax.toy.common.ledger.item.LedgerItemService
import com.nokchax.toy.common.ledger.question.LedgerQuestionQueryService
import com.nokchax.toy.common.ledger.question.QuestionView
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.format.DateTimeFormatter
import java.util.Locale

/** claude-agent 세션에 글을 넘기고 그 답을 전한다 */
@Component
class AgentAnswerer(
    private val agent: ClaudeAgent,
    private val questionQueryService: LedgerQuestionQueryService,
    private val itemService: LedgerItemService,
    private val chatService: LedgerChatService,
    private val clock: Clock,
) {
    /** 세션을 쓸 수 없으면 null */
    fun answer(chatId: Long, replyToMessageId: Int?, text: String): AnswerOutcome? {
        if (!agent.enabled) return null
        val reply = agent.chat(chatId, message(chatId, replyToMessageId, text)) ?: return null
        return outcome(chatId, reply)
    }

    fun confirm(chatId: Long, confirmId: String, approve: Boolean): AnswerOutcome {
        val reply = agent.confirm(chatId, confirmId, approve) ?: return AnswerOutcome("확인을 넘기지 못했다옹 (claude-agent 에 닿지 않음). 다시 말해줘라옹")
        return outcome(chatId, reply)
    }

    internal fun message(chatId: Long, replyToMessageId: Int?, text: String): String {
        val context = if (replyToMessageId == null) openQuestions(chatId) else listOf(repliedMessage(chatId, replyToMessageId))
        return (listOf("[지금] ${clock.now().format(TIME)}") + context + "[글] $text").joinToString("\n")
    }

    private fun openQuestions(chatId: Long): List<String> = questionQueryService.openQuestions(chatId)
        .filter { it.status == LedgerQuestionStatus.ASKED }
        .take(OPEN_QUESTIONS)
        .map { "[답을 기다리는 질문] 질문 #${it.id} · 결제 #${it.transactionId} · ${it.paidAt.format(LedgerFormats.TIME)} ${LedgerFormats.payment(it)}" }

    private fun repliedMessage(chatId: Long, messageId: Int): String {
        val question = questionQueryService.byMessage(chatId, messageId)
        val line = chatService.botMessage(chatId, messageId)
        val ids = ids(question, question?.transactionId ?: line?.transactionId)
        val text = line?.text ?: question?.let { LedgerFormats.closed(it) } ?: "(기록에 없는 메시지)"
        return "[답장한 봇 메시지] $ids${text.replace("\n", " / ").take(REPLY_LENGTH)}"
    }

    private fun ids(question: QuestionView?, transactionId: Long?): String {
        val ids = listOfNotNull(question?.let { "질문 #${it.id}" }, transactionId?.let { "결제 #$it" })
        return if (ids.isEmpty()) "" else "(${ids.joinToString(" · ")}) "
    }

    private fun outcome(chatId: Long, reply: AgentReply): AnswerOutcome {
        if (reply.status != "confirm" || reply.confirmId == null) return AnswerOutcome(reply.text.orEmpty().ifBlank { "(답이 비어 있다옹)" })
        return AnswerOutcome(
            reply = LedgerAnswerFormats.agentConfirm(reply.tool ?: "?", target(chatId, reply.input.orEmpty())),
            buttons = LedgerAnswerFormats.agentConfirmButtons(reply.confirmId),
        )
    }

    /** 세션이 하려는 작업의 대상. 아는 결제면 id 대신 결제 내용을 보여 준다 */
    private fun target(chatId: Long, input: Map<String, Any?>): String {
        val transactionId = (input[TRANSACTION_ID] as? Number)?.toLong()
        val payment = transactionId?.let { paymentText(chatId, it) }
        val others = if (payment == null) input else input - TRANSACTION_ID
        return listOfNotNull(payment, others.entries.joinToString(", ") { (name, value) -> "$name=$value" }.ifEmpty { null }).joinToString("\n")
    }

    private fun paymentText(chatId: Long, transactionId: Long): String? = runCatching { "결제 #$transactionId ${LedgerFormats.paymentItems(itemService.paymentItems(chatId, transactionId))}" }.getOrNull()

    companion object {
        private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd(E) HH:mm", Locale.KOREAN)
        private const val TRANSACTION_ID = "transactionId"
        private const val REPLY_LENGTH = 300
        private const val OPEN_QUESTIONS = 3
    }
}
