package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.function.trimToNull
import com.nokchax.toy.common.ledger.chat.ChatLine
import com.nokchax.toy.common.ledger.query.TransactionView
import com.nokchax.toy.common.ledger.question.QuestionView
import java.time.ZonedDateTime

interface MessageRouter {
    val enabled: Boolean

    fun route(context: RouteContext): RouteDecision
}

data class RouteContext(
    val text: String,
    val now: ZonedDateTime,
    val replyToMessageId: Int?,
    /** 답장한 메시지. 답장이어도 기록에 없는 메시지면 null */
    val replyTo: ChatLine?,
    val openQuestions: List<QuestionView>,
    val recentPayments: List<TransactionView>,
    val conversation: List<ChatLine>,
) {
    val knownTransactionIds: Set<Long>
        get() = recentPayments.map { it.id }.toSet() + openQuestions.map { it.transactionId } + listOfNotNull(replyTo?.transactionId) + conversation.mapNotNull { it.transactionId }

    val isReply: Boolean get() = replyToMessageId != null

    val repliedQuestion: QuestionView?
        get() = replyToMessageId?.let { messageId -> openQuestions.find { it.telegramMessageId == messageId } }

    /** 답장이면 Claude 가 고른 질문([chosenId])과 상관없이 답장한 질문 */
    fun questionToAnswer(chosenId: Long?): QuestionView? = if (isReply) repliedQuestion else openQuestions.find { it.id == chosenId }
}

enum class RouteAction(val label: String) {
    ANSWER("질문의 답"),
    REVISE("품목 고치기"),
    DELETE("결제 지우기"),
    FIND_DELETE("지울 결제 찾기"),
    MANUAL("직접 기록"),
    SUMMARY("합계 보기"),
    UNCLEAR("알 수 없음"),
}

data class RouteDecision(
    val action: RouteAction,
    val questionId: Long?,
    val transactionId: Long?,
    val searchMerchant: String?,
    val searchDays: Int?,
    val reason: String,
)

data class RouteOutput(
    val action: RouteAction,
    val questionId: Long,
    val transactionId: Long,
    val searchMerchant: String,
    val searchDays: Int,
    val reason: String,
) {
    fun toDecision() = RouteDecision(
        action = action,
        questionId = questionId.takeIf { it > 0 },
        transactionId = transactionId.takeIf { it > 0 },
        searchMerchant = searchMerchant.trimToNull(),
        searchDays = searchDays.takeIf { it > 0 },
        reason = reason.trim(),
    )
}
