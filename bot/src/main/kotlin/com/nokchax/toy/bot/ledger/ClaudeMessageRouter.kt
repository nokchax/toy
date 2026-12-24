package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.ledger.LedgerFormats.TIME
import com.nokchax.toy.common.domain.ledger.ChatDirection
import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.ledger.chat.ChatLine
import com.nokchax.toy.common.ledger.item.ItemView
import com.nokchax.toy.common.ledger.money
import com.nokchax.toy.common.ledger.query.TransactionView
import com.nokchax.toy.common.ledger.question.QuestionView
import org.springframework.stereotype.Component

@Component
class ClaudeMessageRouter(
    private val claude: ClaudeClient,
) : MessageRouter {
    override val enabled: Boolean get() = claude.enabled

    override fun route(context: RouteContext): RouteDecision = claude.call("ledger.route", routeParams(context)).toDecision()

    internal fun routeParams(context: RouteContext) = claude.params(SYSTEM, prompt(context), RouteOutput::class.java)

    private fun prompt(context: RouteContext): String = listOf(
        "<now>${context.now.format(TIME)}</now>",
        replyTo(context),
        block("open_questions", context.openQuestions.map { "- ${question(it)}" }),
        block("recent_payments", context.recentPayments.map { "- ${payment(it)}" }),
        block("conversation", context.conversation.map { line(it) }),
        block("message", listOf(context.text)),
    ).joinToString("\n")

    private fun replyTo(context: RouteContext): String {
        if (!context.isReply) return "<reply_to>답장 아님</reply_to>"
        val message = context.replyTo?.let { line(it) } ?: "(기록에 없는 메시지)"
        val question = context.repliedQuestion?.let { "답을 기다리는 질문 #${it.id}" } ?: "답을 기다리는 질문이 아님"
        return block("reply_to", listOf(message, question))
    }

    private fun block(tag: String, lines: List<String>): String = (listOf("<$tag>") + lines + "</$tag>").joinToString("\n")

    private fun question(q: QuestionView) = "질문 #${q.id} · 결제 #${q.transactionId} · ${q.paidAt.format(TIME)} · ${LedgerFormats.payment(q)} · ${q.status}"

    private fun payment(t: TransactionView): String = listOfNotNull(
        "결제 #${t.id}",
        t.paidAt.format(TIME),
        "${t.merchant ?: LedgerMerchant.UNKNOWN_NAME} ${t.amount.money(t.currency)}",
        t.category?.let { "분류 ${it.label}" },
        items(t.items),
        t.tags.takeIf { it.isNotEmpty() }?.let { tags -> "태그 ${tags.joinToString(" ") { "#$it" }}" },
        t.questionStatus?.let { "질문 $it" },
        t.canceledAt?.let { "카드 취소됨" },
    ).joinToString(" · ")

    private fun items(items: List<ItemView>): String? {
        if (items.isEmpty()) return null
        val names = items.take(SHOWN_ITEMS).joinToString(", ") { it.name }
        val more = items.size - SHOWN_ITEMS
        return "품목 $names" + if (more > 0) " 외 ${more}개" else ""
    }

    private fun line(c: ChatLine): String = buildString {
        append("[${c.at.format(TIME)}] ")
        append(if (c.direction == ChatDirection.IN) "나" else "봇")
        c.telegramMessageId?.let { append(" 메시지#$it") }
        c.replyToMessageId?.let { append(" (메시지#$it 에 답장)") }
        c.transactionId?.let { append(" (결제 #$it)") }
        append(": ")
        append(c.text.replace("\n", " / ").ellipsis(LINE_LENGTH))
    }

    companion object {
        private const val LINE_LENGTH = 200
        private const val SHOWN_ITEMS = 3

        private val SYSTEM = """
            가계부 텔레그램 봇이 사람에게서 일반 글(명령어가 아닌 글)을 받았다 (<message>).
            이 글을 어떻게 처리할지 action 하나와 대상 id 를 고른다. 직접 처리하지 않는다.
            <reply_to> 는 사람이 답장한 봇 메시지, <open_questions> 는 "무엇을 샀는지" 답을 기다리는 질문,
            <recent_payments> 는 최근 결제(최근 것부터), <conversation> 은 최근 대화(오래된 것부터)다.

            action:
            - ANSWER: 답을 기다리는 질문에 무엇을 샀는지 답한 글 ("아아랑 샌드위치", "회식"). questionId 에 그 질문 id.
              질문 메시지에 답장했으면 그 질문. 답장이 아니면 대화 흐름상 가장 최근에 물어본 질문.
              <reply_to> 에 "답을 기다리는 질문이 아님" 이 있으면 ANSWER 를 고르지 않는다.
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
