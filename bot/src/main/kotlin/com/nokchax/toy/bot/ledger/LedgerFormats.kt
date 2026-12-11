package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.bot.command.buttons
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.ledger.item.DeletedPayment
import com.nokchax.toy.common.ledger.item.ItemView
import com.nokchax.toy.common.ledger.item.ManualResult
import com.nokchax.toy.common.ledger.item.PaymentInfo
import com.nokchax.toy.common.ledger.item.PaymentItems
import com.nokchax.toy.common.ledger.query.RawMessageView
import com.nokchax.toy.common.ledger.query.TransactionView
import com.nokchax.toy.common.ledger.question.QuestionView
import com.nokchax.toy.common.ledger.withdrawal.WithdrawalTarget
import java.math.BigDecimal
import java.text.DecimalFormat
import java.time.format.DateTimeFormatter

object LedgerFormats {
    internal val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
    private val DAY = DateTimeFormatter.ofPattern("MM-dd")
    private const val PICK_MERCHANT_LENGTH = 18
    private const val UNHANDLED_TEXT_LENGTH = 100
    private const val UNHANDLED_REPLY_LENGTH = 40
    private const val CHOICE_LENGTH = 24

    fun BigDecimal.money(currency: String): String = DecimalFormat("#,##0.##").format(this) + if (currency == "KRW") "원" else " $currency"

    fun withKrw(amount: BigDecimal, currency: String, amountKrw: BigDecimal?): String = amount.money(currency) + (amountKrw?.takeIf { currency != "KRW" }?.let { " (≈${it.money("KRW")})" } ?: "")

    fun paid(amount: BigDecimal, currency: String, refund: Boolean, amountKrw: BigDecimal? = null): String = if (refund) "+${withKrw(amount.negate(), currency, amountKrw?.negate())} (환급)" else withKrw(amount, currency, amountKrw)

    fun payment(q: QuestionView): String = "${q.merchant} ${q.amount.money(q.currency)}"

    fun question(q: QuestionView): String = buildString {
        appendLine("💳 ${payment(q)}")
        append(q.paidAt.format(TIME))
        q.paymentMethod?.let { append(" · $it") }
        appendLine()
        appendLine()
        append("뭘 샀는지 이 메시지에 답장해줘라옹 (예: 아아랑 샌드위치, 아아는 동료꺼)")
    }

    fun questionButtons(q: QuestionView): List<List<Button>> = buttons(
        *q.choices.mapIndexed { i, choice -> listOf(Button("↩️ ${choice.ellipsis(CHOICE_LENGTH)}", "/lg pick ${q.id} ${i + 1}")) }.toTypedArray(),
        listOf(Button("⏭ 건너뛰기", "/lg skip ${q.id}"), Button("🔕 이 가게는 안 묻기", "/lg never ${q.id}")),
        listOf(Button("🗑 결제 아님 (삭제)", "/lg del ${q.transactionId}")),
    )

    fun closedButtons(q: QuestionView): List<List<Button>> = when (q.status) {
        LedgerQuestionStatus.ANSWERED, LedgerQuestionStatus.SKIPPED -> itemButtons(q.transactionId)
        else -> emptyList()
    }

    fun closed(q: QuestionView): String = when (q.status) {
        LedgerQuestionStatus.ANSWERED -> "✅ ${payment(q)}\n→ ${q.answer}"
        LedgerQuestionStatus.SKIPPED -> "⏭ ${payment(q)} (건너뜀)"
        LedgerQuestionStatus.CANCELED -> "↩️ ${payment(q)} (결제 취소)"
        else -> question(q)
    }

    private fun item(item: ItemView): String = buildString {
        append("→ ${item.name}")
        if (item.quantity > 1) append(" ×${item.quantity}")
        item.amount?.let { append(" ${it.money("KRW")}") }
        append(" (${item.category.label})")
        item.memo?.let { append(" · $it") }
    }

    fun interpreted(payment: PaymentInfo, answer: String, items: List<ItemView>): String = buildString {
        append("✅ ${payment.merchant} ${paid(payment.amount, payment.currency, payment.refund)}")
        if (items.isEmpty()) append("\n→ $answer") else items.forEach { append("\n${item(it)}") }
    }

    fun paymentItems(p: PaymentItems): String = buildString {
        append(interpreted(p.payment, p.answer, p.items))
        if (p.items.isEmpty()) p.category?.let { append(" (${it.label})") }
        if (p.tags.isNotEmpty()) append("\n${LedgerTagFormats.labels(p.tags).trim()}")
    }

    fun filledFromHistory(p: PaymentItems): String = "${paymentItems(p)}\n\n🔁 같은 가게에서 같은 금액으로 늘 사던 걸로 채웠다옹. 틀렸으면 이 메시지에 답장해서 고쳐줘라옹"

    fun itemButtons(transactionId: Long): List<List<Button>> = buttons(listOf(Button("🏷 분류 바꾸기", "/lg recat $transactionId"), Button("🗑 삭제", "/lg del $transactionId")))

    fun deleteConfirm(p: PaymentItems): String = "${paymentItems(p)}\n\n🗑 이 결제를 아예 지울까옹? 목록 · 합계 어디에도 안 남는다옹\n" +
        if (p.rawMessageId != null) "(알림 원문은 남아서 되돌릴 수 있다옹)" else "(직접 적은 결제라 지우면 되돌릴 수 없다옹)"

    fun deleteConfirmButtons(transactionId: Long): List<List<Button>> = buttons(
        listOf(Button("🗑 지우기", "/lg delok $transactionId"), Button("↩️ 그대로", "/lg items $transactionId")),
    )

    fun deleted(d: DeletedPayment): String = "🗑 지웠다옹\n${paymentItems(d.payment)}"

    fun deletedButtons(d: DeletedPayment): List<List<Button>> = d.rawMessageId?.let { buttons(listOf(Button("↩️ 되돌리기", "/lg undel $it"))) } ?: emptyList()

    fun agentConfirm(tool: String, target: String): String = buildString {
        appendLine("🔐 이렇게 할까옹?")
        appendLine("- 작업: ${AGENT_TOOL_LABELS[tool] ?: tool}")
        if (target.isNotBlank()) appendLine("- 대상: $target")
        append("(10분 안에 고르지 않으면 하지 않는다옹)")
    }

    fun agentConfirmButtons(confirmId: String): List<List<Button>> = buttons(
        listOf(Button("▶ 실행", "/lg agentok $confirmId"), Button("✋ 그만", "/lg agentno $confirmId")),
    )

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
        *list.map { listOf(Button("🗑 ${(it.merchant ?: "(가맹점 모름)").ellipsis(PICK_MERCHANT_LENGTH)} ${paid(it.amount, it.currency, it.refund)} · ${it.paidAt.format(DAY)}", "/lg del ${it.id}")) }.toTypedArray(),
    )

    fun categoryPicker(p: PaymentItems): String = "${paymentItems(p)}\n\n🏷 어떤 분류로 바꿀까옹? 품목이 여럿이면 모두 바꾼다옹"

    /** 콜백 64바이트 제한이라 이름 대신 순번을 보낸다 (대분류 순번 · choices 순번) */
    fun majorButtons(transactionId: Long, choices: List<Category>, current: Category?): List<List<Button>> = buttons(
        *majors(choices).mapIndexed { i, major ->
            val label = if (major == current?.major) "✔ $major" else major
            val leaf = choices.indexOf(Category(major))
            Button(label, if (leaf >= 0) "/lg setcat $transactionId ${leaf + 1}" else "/lg recat $transactionId ${i + 1}")
        }.chunked(3).toTypedArray(),
        listOf(Button("↩️ 그대로", "/lg items $transactionId")),
    )

    fun minorButtons(transactionId: Long, major: String, choices: List<Category>, current: Category?): List<List<Button>> = buttons(
        *choices.mapIndexedNotNull { i, category ->
            category.takeIf { it.major == major }?.let {
                Button(if (it == current) "✔ ${it.minor}" else it.minor ?: it.major, "/lg setcat $transactionId ${i + 1}")
            }
        }.chunked(3).toTypedArray(),
        listOf(Button("← 대분류", "/lg recat $transactionId"), Button("↩️ 그대로", "/lg items $transactionId")),
    )

    fun majors(choices: List<Category>): List<String> = choices.map { it.major }.distinct()

    fun manual(result: ManualResult): String = buildString {
        append("${result.merchant} ${result.amount.money("KRW")}")
        result.items.forEach { append("\n${item(it)}") }
        if (result.tags.isNotEmpty()) append("\n${LedgerTagFormats.labels(result.tags).trim()} 태그를 붙였다옹")
    }

    /** 텔레그램 메시지 한도(4096자) 안에 들어가게 보여 줄 결제 수 */
    private const val MAX_LIST = 40

    fun transactions(title: String, list: List<TransactionView>): String = buildString {
        if (list.isEmpty()) {
            append("🧾 $title 결제가 없다옹")
            return@buildString
        }
        val live = list.filter { it.canceledAt == null }
        val inKrw = live.filter { it.amountKrw != null }
        append("🧾 $title 결제 ${live.size}건 · 합계 ${inKrw.sumOf { it.amountKrw!! }.money("KRW")}")
        if (inKrw.any { it.currency != "KRW" }) append(" (외화 환산 포함)")
        live.filter { it.amountKrw == null }.groupBy { it.currency }.forEach { (currency, items) -> append(" + ${items.sumOf { it.amount }.money(currency)} (환산 전)") }
        append(subtotals(inKrw))
        appendLine()

        list.take(MAX_LIST).forEach {
            append("\n${it.paidAt.format(TIME)} ${it.merchant ?: "(가맹점 모름)"} ${paid(it.amount, it.currency, it.refund, it.amountKrw)}")
            if (it.canceledAt != null) append(" (취소)")
            if (it.refund && it.canceledAt == null && it.category == null) append(" · 분류 정하기: /lg recat ${it.id}")
            append(LedgerTagFormats.labels(it.tags))
            when {
                it.items.isNotEmpty() -> append(" → ${it.items.joinToString(", ") { item -> item.name }.ellipsis(30)} (${it.category?.label ?: "-"})")
                it.questionStatus == LedgerQuestionStatus.ANSWERED -> append(" → ${it.answer?.ellipsis(30)}")
                it.questionStatus?.open == true -> append(" → ❔")
            }
        }
        if (list.size > MAX_LIST) append("\n… 외 ${list.size - MAX_LIST}건")
    }

    private fun subtotals(inKrw: List<TransactionView>): String {
        if (inKrw.none { it.category != null }) return ""
        fun List<TransactionView>.total() = sumOf { it.amountKrw!! }
        val byMajor = inKrw.groupBy { it.category?.major ?: UNCATEGORIZED }.entries.sortedByDescending { (_, list) -> list.total() }
        return byMajor.joinToString(" · ", "\n") { (major, list) ->
            val minors = list.filter { it.category?.minor != null }.groupBy { it.category!!.minor!! }
                .entries.sortedByDescending { (_, items) -> items.total() }
                .joinToString(", ") { (minor, items) -> "$minor ${items.total().money("KRW")}" }
            "$major ${list.total().money("KRW")}" + if (minors.isEmpty()) "" else " ($minors)"
        }
    }

    private const val UNCATEGORIZED = "미분류"

    fun categories(list: List<Category>): String = buildString {
        append("🏷 분류")
        list.groupBy { it.major }.forEach { (major, rows) ->
            val minors = rows.mapNotNull { it.minor }
            append("\n$major")
            if (minors.isNotEmpty()) append(" > ${minors.joinToString(" · ")}")
        }
        append("\n\n추가: /lg cat add 식비 야식 · /lg cat add 반려동물")
        append("\n삭제: /lg cat del 식비 야식 (그 분류 품목은 식비 > 기타로)")
    }

    fun openList(questions: List<QuestionView>): String = buildString {
        if (questions.isEmpty()) {
            append("답을 기다리는 질문이 없다옹")
            return@buildString
        }
        append("🧾 답을 기다리는 결제 ${questions.size}건")
        questions.forEach { append("\n#${it.id} ${it.paidAt.format(TIME)} ${payment(it)}") }
        append("\n\n질문 메시지에 답장하면 그 결제에 기록한다옹\n결제 목록은 /lg list")
    }

    fun questionList(questions: List<QuestionView>, status: LedgerQuestionStatus?, limit: Int): String = buildString {
        append("❓ 질문${status?.let { " ($it)" } ?: ""} 최근 ${minOf(limit, questions.size)}건")
        if (questions.isEmpty()) append("\n없다옹")
        questions.take(limit).forEach { q ->
            append("\n#${q.id} ${q.paidAt.format(TIME)} ${payment(q)} · ${q.status}")
            q.answer?.let { append("\n   └ ").append(it.ellipsis(CHOICE_LENGTH * 2)) }
        }
    }

    fun rawMessages(list: List<RawMessageView>, status: LedgerParseStatus?, limit: Int): String = buildString {
        append("📨 알림 원문${status?.let { " ($it)" } ?: ""} 최근 ${minOf(limit, list.size)}건")
        if (list.isEmpty()) append("\n없다옹")
        list.take(limit).forEach { append("\n\n").append(rawMessage(it)) }
    }

    fun rawMessage(m: RawMessageView): String = buildString {
        append("#${m.id} ${m.receivedAt.format(TIME)} ${m.sender ?: "-"} · ${m.parseStatus}")
        m.parseError?.let { append(" (").append(it.ellipsis(CHOICE_LENGTH * 2)).append(')') }
        append("\n").append(m.body.replace('\n', ' ').ellipsis(RAW_BODY_LENGTH))
    }

    fun withdrawals(list: List<WithdrawalTarget>, usage: String): String = if (list.isEmpty()) {
        "🏦 출금을 결제로 넣는 상대가 없다옹\n$usage"
    } else {
        "🏦 출금을 결제로 넣는 상대\n" + list.joinToString("\n") { "· ${it.counterparty} → ${it.name} (${it.category ?: "분류 없음"})" }
    }

    fun withdrawalAdded(target: WithdrawalTarget): String = "🏦 다음 출금부터 ${target.counterparty} 로 나가는 돈을 ${target.name} (${target.category}) 로 넣는다옹"

    fun canceledButtons(transactionId: Long): List<List<Button>> = buttons(listOf(Button("↩️ 취소 되돌리기", "/lg uncancel $transactionId")))

    private const val RAW_BODY_LENGTH = 120
}
