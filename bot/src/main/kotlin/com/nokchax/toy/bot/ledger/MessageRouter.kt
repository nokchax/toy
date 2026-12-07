package com.nokchax.toy.bot.ledger

import com.anthropic.models.messages.ContentBlockParam
import com.nokchax.toy.common.domain.ledger.ChatDirection
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.ledger.chat.ChatLine
import com.nokchax.toy.common.ledger.query.TransactionView
import com.nokchax.toy.common.ledger.question.QuestionView
import org.springframework.stereotype.Component
import java.text.DecimalFormat
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * 일반 글(명령어가 아닌 글)을 어떻게 처리할지 고른다 (LLM). 고르기만 하고 실행은 LedgerAnswerHandler 가 한다.
 * 구현은 ClaudeMessageRouter, 테스트에서는 가짜로 바꾼다. 쓸 수 없으면(키 없음 · 오류) 규칙으로 처리한다.
 */
interface MessageRouter {
    val enabled: Boolean

    fun route(context: RouteContext): RouteDecision
}

/** 판단에 넘기는 것: 글, 답장한 메시지, 답을 기다리는 질문, 최근 결제, 최근 대화 */
data class RouteContext(
    val text: String,
    val now: ZonedDateTime,
    /** 사람이 답장한 봇 메시지 (답장이 아니면 null) */
    val replyTo: ChatLine?,
    val openQuestions: List<QuestionView>,
    /** 최근 것부터 */
    val recentPayments: List<TransactionView>,
    /** 오래된 것부터 */
    val conversation: List<ChatLine>,
) {
    /** 판단 결과에 나와도 되는 결제 id (넘긴 것만) */
    val knownTransactionIds: Set<Long>
        get() = recentPayments.map { it.id }.toSet() + openQuestions.map { it.transactionId } + listOfNotNull(replyTo?.transactionId) + conversation.mapNotNull { it.transactionId }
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
    /** 왜 그렇게 골랐는지 (UNCLEAR 면 무엇이 부족한지) */
    val reason: String,
)

/** 구조화된 출력 스키마. 모든 필드를 채우게 하고, 쓰지 않는 값은 0 · 빈 문자열 */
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
        searchMerchant = searchMerchant.trim().ifEmpty { null },
        searchDays = searchDays.takeIf { it > 0 },
        reason = reason.trim(),
    )
}

@Component
class ClaudeMessageRouter(
    private val claude: ClaudeClient,
) : MessageRouter {
    override val enabled: Boolean get() = claude.enabled

    override fun route(context: RouteContext): RouteDecision = claude.call("ledger.route", routeParams(context)).toDecision()

    internal fun routeParams(context: RouteContext) = claude.params(SYSTEM, listOf(ContentBlockParam.ofText(prompt(context))), RouteOutput::class.java)

    companion object {
        private val TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm")
        private const val LINE_LENGTH = 200

        private fun money(view: TransactionView) = DecimalFormat("#,##0.##").format(view.amount) + if (view.currency == "KRW") "원" else " ${view.currency}"

        private fun payment(view: TransactionView) = buildString {
            append("결제 #${view.id} · ${view.paidAt.format(TIME)} · ${view.merchant ?: "(가맹점 모름)"} ${money(view)}")
            view.category?.let { append(" · 분류 ${it.label}") }
            if (view.items.isNotEmpty()) append(" · 품목 ${view.items.take(3).joinToString(", ") { it.name }}${if (view.items.size > 3) " 외 ${view.items.size - 3}개" else ""}")
            if (view.tags.isNotEmpty()) append(" · 태그 ${view.tags.joinToString(" ") { "#$it" }}")
            view.questionStatus?.let { append(" · 질문 $it") }
            if (view.canceledAt != null) append(" · 카드 취소됨")
        }

        private fun line(c: ChatLine) = buildString {
            append("[${c.at.format(TIME)}] ")
            append(if (c.direction == ChatDirection.IN) "나" else "봇")
            c.telegramMessageId?.let { append(" 메시지#$it") }
            c.replyToMessageId?.let { append(" (메시지#$it 에 답장)") }
            c.transactionId?.let { append(" (결제 #$it)") }
            append(": ")
            append(c.text.replace("\n", " / ").ellipsis(LINE_LENGTH))
        }

        internal fun prompt(context: RouteContext) = buildString {
            appendLine("<now>${context.now.format(TIME)}</now>")
            context.replyTo?.let { appendLine("<reply_to>\n${line(it)}\n</reply_to>") } ?: appendLine("<reply_to>답장 아님</reply_to>")
            appendLine("<open_questions>")
            context.openQuestions.forEach { appendLine("- 질문 #${it.id} · 결제 #${it.transactionId} · ${it.paidAt.format(TIME)} · ${it.merchant} ${DecimalFormat("#,##0.##").format(it.amount)}${if (it.currency == "KRW") "원" else " ${it.currency}"} · ${it.status}") }
            appendLine("</open_questions>")
            appendLine("<recent_payments>")
            context.recentPayments.forEach { appendLine("- ${payment(it)}") }
            appendLine("</recent_payments>")
            appendLine("<conversation>")
            context.conversation.forEach { appendLine(line(it)) }
            appendLine("</conversation>")
            appendLine("<message>")
            appendLine(context.text)
            append("</message>")
        }

        private val SYSTEM = """
            가계부 텔레그램 봇이 사람에게서 일반 글(명령어가 아닌 글)을 받았다 (<message>).
            이 글을 어떻게 처리할지 action 하나와 대상 id 를 고른다. 직접 처리하지 않는다.
            <reply_to> 는 사람이 답장한 봇 메시지, <open_questions> 는 "무엇을 샀는지" 답을 기다리는 질문,
            <recent_payments> 는 최근 결제(최근 것부터), <conversation> 은 최근 대화(오래된 것부터)다.

            action:
            - ANSWER: 답을 기다리는 질문에 무엇을 샀는지 답한 글 ("아아랑 샌드위치", "회식"). questionId 에 그 질문 id.
              질문 메시지에 답장했으면 그 질문. 답장이 아니면 대화 흐름상 가장 최근에 물어본 질문.
            - REVISE: 이미 기록된 결제의 품목 · 분류 · 금액을 고쳐 달라는 글 ("마른오징어는 간식이야", "콜라는 빼줘"). transactionId.
            - DELETE: 결제를 지워 달라는 글 ("이거 지워줘", "방금 것 삭제", "결제 아니야"). 어느 결제인지 하나로 정할 수 있으면 transactionId.
            - FIND_DELETE: 지워 달라는데 넘긴 정보로 결제를 하나로 정할 수 없을 때. searchMerchant 에 가게 이름에 들어갈 단어, searchDays 에 며칠 안에서 찾을지 (말이 없으면 30).
            - MANUAL: 카드 알림이 오지 않은 지출을 새로 적는 글 ("점심 김치찌개 9000원", "편의점 물 1500"). 금액이 있어야 한다.
            - SUMMARY: 얼마 썼는지 묻는 글 ("이번 달 얼마 썼어?", "오늘 지출").
            - UNCLEAR: 위 어느 것인지 정할 수 없거나, 가계부와 상관없는 글, 봇이 할 수 없는 요청.

            규칙:
            - "방금 것", "아까 그거", "이거", "그거" 는 <reply_to> 가 있으면 그 메시지의 결제, 없으면 <conversation> 에서 가장 최근에 이야기한 결제다.
            - 글에 "삭제" 같은 말이 있어도 질문에 대한 답이면 ANSWER 다 (예: "메뉴에서 삭제된 거 샀어").
            - 카드사가 취소한 결제("카드 취소됨")도 사람이 지워 달라면 DELETE 다.
            - id 는 넘긴 목록에 있는 것만 쓴다. 지어내지 않는다. 쓰지 않는 id 는 0, 쓰지 않는 글자는 빈 문자열, searchDays 는 0.
            - reason 에 왜 그렇게 골랐는지 한국어 한 문장. UNCLEAR 면 무엇이 부족해서 정할 수 없는지 적는다 (사람에게 그대로 보여 준다).
        """.trimIndent()
    }
}
