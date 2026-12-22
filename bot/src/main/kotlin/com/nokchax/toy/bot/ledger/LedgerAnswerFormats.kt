package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.bot.command.buttons
import com.nokchax.toy.bot.ledger.LedgerFormats.money
import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.ledger.query.TransactionView
import java.time.format.DateTimeFormatter

/** 사람이 보낸 일반 글에 하는 답 */
object LedgerAnswerFormats {
    fun agentConfirm(tool: String, target: String): String = buildString {
        appendLine("🔐 이렇게 할까옹?")
        appendLine("- 작업: ${AGENT_TOOL_LABELS[tool] ?: tool}")
        if (target.isNotBlank()) appendLine("- 대상: $target")
        append("(10분 안에 고르지 않으면 하지 않는다옹)")
    }

    fun agentConfirmButtons(confirmId: String): List<List<Button>> = buttons(
        listOf(Button("▶ 실행", "/lg agentok $confirmId"), Button("✋ 그만", "/lg agentno $confirmId")),
    )

    fun unhandled(context: RouteContext, decision: RouteDecision, failure: String?): String = buildString {
        appendLine("🤔 처리하지 못했다옹")
        append("• 요청: \"${context.text.ellipsis(UNHANDLED_TEXT_LENGTH)}\"")
        context.replyTo?.let { append(" (답장: ${it.text.replace("\n", " ").ellipsis(UNHANDLED_REPLY_LENGTH)})") }
        appendLine()
        appendLine("• 살펴본 것: 답을 기다리는 질문 ${context.openQuestions.size}개 · 최근 결제 ${context.recentPayments.size}개 · 최근 대화 ${context.conversation.size}개")
        appendLine("• 판단: ${decision.action.label} — ${decision.reason.ifBlank { "이유 없음" }}")
        appendLine("• 결과: 아무것도 바꾸지 않았다옹${failure?.let { " ($it)" } ?: ""}")
        append("• 이렇게 해 보라옹: 그 결제 메시지에 답장해서 다시 말하거나, /lg list 로 찾아 버튼을 눌러줘라옹. 명령어는 /help")
    }

    fun deletePicker(words: List<String>, matched: Boolean): String = if (matched) {
        "🗑 어떤 결제를 지울까옹? (누르면 한 번 더 묻는다옹)"
    } else {
        "🗑 ${words.joinToString(" ") { "\"$it\"" }.ifEmpty { "그 말" }} 이(가) 들어간 결제를 못 찾았다옹. 최근 결제 중에서 골라줘라옹"
    }

    fun deletePickerButtons(list: List<TransactionView>): List<List<Button>> = buttons(
        *list.map { listOf(Button("🗑 ${(it.merchant ?: LedgerMerchant.UNKNOWN_NAME).ellipsis(PICK_MERCHANT_LENGTH)} ${it.amount.money(it.currency)} · ${it.paidAt.format(DAY)}", "/lg del ${it.id}")) }.toTypedArray(),
    )

    private val DAY = DateTimeFormatter.ofPattern("MM-dd")
    private const val PICK_MERCHANT_LENGTH = 18
    private const val UNHANDLED_TEXT_LENGTH = 100
    private const val UNHANDLED_REPLY_LENGTH = 40

    private val AGENT_TOOL_LABELS = mapOf(
        "ledger_delete_transaction" to "결제 아예 지우기",
        "ledger_cancel_transaction" to "결제를 취소로 표시",
        "reprocess_ledger" to "알림 원문 다시 처리",
        "register_crawl" to "크롤 등록",
        "run_crawl" to "크롤 지금 실행",
        "set_crawl_active" to "크롤 켜기 · 끄기",
        "change_crawl_cron" to "크롤 주기 바꾸기",
        "change_crawl_fetch_method" to "크롤 가져오는 방법 바꾸기",
        "set_crawl_track_value" to "크롤 값 추이 저장 켜기 · 끄기",
        "add_crawl_filter" to "크롤 필터 추가",
        "remove_crawl_filter" to "크롤 필터 빼기",
        "order_browser_login" to "주문내역 브라우저 로그인 창 열기",
        "order_browser_close" to "주문내역 브라우저 로그인 창 닫기",
        "order_browser_open" to "주문내역 브라우저로 페이지 열기",
        "order_browser_get" to "주문내역 브라우저로 데이터 읽기",
    )
}
