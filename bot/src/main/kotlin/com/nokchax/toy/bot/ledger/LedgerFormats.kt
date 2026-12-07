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

    /** 버튼 글자 수 (텔레그램 버튼은 길면 잘린다) */
    private const val CHOICE_LENGTH = 24

    fun BigDecimal.money(currency: String): String = DecimalFormat("#,##0.##").format(this) + if (currency == "KRW") "원" else " $currency"

    fun withKrw(amount: BigDecimal, currency: String, amountKrw: BigDecimal?): String = amount.money(currency) + (amountKrw?.takeIf { currency != "KRW" }?.let { " (≈${it.money("KRW")})" } ?: "")

    fun payment(q: QuestionView): String = "${q.merchant} ${q.amount.money(q.currency)}"

    fun question(q: QuestionView): String = buildString {
        appendLine("💳 ${payment(q)}")
        append(q.paidAt.format(TIME))
        q.paymentMethod?.let { append(" · $it") }
        appendLine()
        appendLine()
        append("뭘 샀는지 이 메시지에 답장해줘라옹 (예: 아아랑 샌드위치, 아아는 동료꺼)")
    }

    /** 최근 답 (한 줄에 하나) · 건너뛰기 · 이 가게는 안 묻기 */
    fun questionButtons(q: QuestionView): List<List<Button>> = buttons(
        *q.choices.mapIndexed { i, choice -> listOf(Button("↩️ ${choice.ellipsis(CHOICE_LENGTH)}", "/lg pick ${q.id} ${i + 1}")) }.toTypedArray(),
        listOf(Button("⏭ 건너뛰기", "/lg skip ${q.id}"), Button("🔕 이 가게는 안 묻기", "/lg never ${q.id}")),
        listOf(Button("🗑 결제 아님 (삭제)", "/lg del ${q.transactionId}")),
    )

    /** 닫힌 질문 메시지 아래 버튼: 답했거나 건너뛴 결제도 나중에 지울 수 있게 */
    fun closedButtons(q: QuestionView): List<List<Button>> = when (q.status) {
        LedgerQuestionStatus.ANSWERED, LedgerQuestionStatus.SKIPPED -> itemButtons(q.transactionId)
        else -> emptyList()
    }

    /** 답한 뒤 질문 메시지를 이렇게 바꾼다 */
    fun closed(q: QuestionView): String = when (q.status) {
        LedgerQuestionStatus.ANSWERED -> "✅ ${payment(q)}\n→ ${q.answer}"
        LedgerQuestionStatus.SKIPPED -> "⏭ ${payment(q)} (건너뜀)"
        LedgerQuestionStatus.CANCELED -> "↩️ ${payment(q)} (결제 취소)"
        else -> question(q)
    }

    /** "→ 아이스 아메리카노 ×2 4,500원 (카페/간식) · 동료 것" */
    private fun item(item: ItemView): String = buildString {
        append("→ ${item.name}")
        if (item.quantity > 1) append(" ×${item.quantity}")
        item.amount?.let { append(" ${it.money("KRW")}") }
        append(" (${item.category.label})")
        item.memo?.let { append(" · $it") }
    }

    /** 답을 품목으로 바꾼 뒤 질문 메시지 */
    fun interpreted(payment: PaymentInfo, answer: String, items: List<ItemView>): String = buildString {
        append("✅ ${payment.merchant} ${payment.amount.money(payment.currency)}")
        if (items.isEmpty()) append("\n→ $answer") else items.forEach { append("\n${item(it)}") }
    }

    /** 결제 하나와 그 품목 (분류 바꾼 뒤). 품목이 없으면 답과 대표 분류 */
    fun paymentItems(p: PaymentItems): String = buildString {
        append(interpreted(p.payment, p.answer, p.items))
        if (p.items.isEmpty()) p.category?.let { append(" (${it.label})") }
        if (p.tags.isNotEmpty()) append("\n${LedgerTagFormats.labels(p.tags).trim()}")
    }

    /** 묻지 않고 지난 품목으로 채운 결제 알림 */
    fun filledFromHistory(p: PaymentItems): String = "${paymentItems(p)}\n\n🔁 같은 가게에서 같은 금액으로 늘 사던 걸로 채웠다옹. 틀렸으면 이 메시지에 답장해서 고쳐줘라옹"

    /** 품목을 보여 준 메시지 아래 버튼 */
    fun itemButtons(transactionId: Long): List<List<Button>> = buttons(listOf(Button("🏷 분류 바꾸기", "/lg recat $transactionId"), Button("🗑 삭제", "/lg del $transactionId")))

    /** 지우기 전에 한 번 묻는다 (버튼을 잘못 누르는 경우) */
    fun deleteConfirm(p: PaymentItems): String = "${paymentItems(p)}\n\n🗑 이 결제를 아예 지울까옹? 목록 · 합계 어디에도 안 남는다옹\n" +
        if (p.rawMessageId != null) "(알림 원문은 남아서 되돌릴 수 있다옹)" else "(직접 적은 결제라 지우면 되돌릴 수 없다옹)"

    fun deleteConfirmButtons(transactionId: Long): List<List<Button>> = buttons(
        listOf(Button("🗑 지우기", "/lg delok $transactionId"), Button("↩️ 그대로", "/lg items $transactionId")),
    )

    fun deleted(d: DeletedPayment): String = "🗑 지웠다옹\n${paymentItems(d.payment)}"

    /** 알림에서 만든 결제만 되돌릴 수 있다 (원문을 다시 처리) */
    fun deletedButtons(d: DeletedPayment): List<List<Button>> = d.rawMessageId?.let { buttons(listOf(Button("↩️ 되돌리기", "/lg undel $it"))) } ?: emptyList()

    /** 상주 Claude 세션이 데이터를 바꾸는 도구를 쓰려 할 때: 무엇을 할지 보여 주고 ▶ 실행 / ✋ 그만 */
    fun agentConfirm(tool: String, target: String): String = buildString {
        appendLine("🔐 이렇게 할까옹?")
        appendLine("- 작업: ${AGENT_TOOL_LABELS[tool] ?: tool}")
        if (target.isNotBlank()) appendLine("- 대상: $target")
        append("(10분 안에 고르지 않으면 하지 않는다옹)")
    }

    fun agentConfirmButtons(confirmId: String): List<List<Button>> = buttons(
        listOf(Button("▶ 실행", "/lg agentok $confirmId"), Button("✋ 그만", "/lg agentno $confirmId")),
    )

    /** 확인이 필요한 MCP 도구의 이름 (ops/claude-agent 의 AUTO_TOOLS 밖) */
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

    /** 일반 글을 처리하지 못했을 때: 요청 · 살펴본 것 · 판단 · 결과 · 해 볼 것 */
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

    /** 답장 없이 "정산서 지워줘" 처럼 보냈을 때: 지울 결제 고르기 (한 줄에 하나) */
    fun deletePicker(words: List<String>, matched: Boolean): String = if (matched) {
        "🗑 어떤 결제를 지울까옹? (누르면 한 번 더 묻는다옹)"
    } else {
        "🗑 ${words.joinToString(" ") { "\"$it\"" }.ifEmpty { "그 말" }} 이(가) 들어간 결제를 못 찾았다옹. 최근 결제 중에서 골라줘라옹"
    }

    fun deletePickerButtons(list: List<TransactionView>): List<List<Button>> = buttons(
        *list.map { listOf(Button("🗑 ${(it.merchant ?: "(가맹점 모름)").ellipsis(PICK_MERCHANT_LENGTH)} ${it.amount.money(it.currency)} · ${it.paidAt.format(DAY)}", "/lg del ${it.id}")) }.toTypedArray(),
    )

    fun categoryPicker(p: PaymentItems): String = "${paymentItems(p)}\n\n🏷 어떤 분류로 바꿀까옹? 품목이 여럿이면 모두 바꾼다옹"

    /**
     * 분류 고르기 1단계: 대분류 (한 줄에 세 개). 소분류가 없는 대분류는 바로 고르고, 있으면 소분류 단계로.
     * 콜백 64바이트 제한이라 이름 대신 순번을 보낸다 (대분류 순번 · choices 순번)
     */
    fun majorButtons(transactionId: Long, choices: List<Category>, current: Category?): List<List<Button>> = buttons(
        *majors(choices).mapIndexed { i, major ->
            val label = if (major == current?.major) "✔ $major" else major
            val leaf = choices.indexOf(Category(major))
            Button(label, if (leaf >= 0) "/lg setcat $transactionId ${leaf + 1}" else "/lg recat $transactionId ${i + 1}")
        }.chunked(3).toTypedArray(),
        listOf(Button("↩️ 그대로", "/lg items $transactionId")),
    )

    /** 분류 고르기 2단계: 그 대분류의 소분류 (한 줄에 세 개), 마지막 줄은 대분류로 돌아가기 · 그대로 두기 */
    fun minorButtons(transactionId: Long, major: String, choices: List<Category>, current: Category?): List<List<Button>> = buttons(
        *choices.mapIndexedNotNull { i, category ->
            category.takeIf { it.major == major }?.let {
                Button(if (it == current) "✔ ${it.minor}" else it.minor ?: it.major, "/lg setcat $transactionId ${i + 1}")
            }
        }.chunked(3).toTypedArray(),
        listOf(Button("← 대분류", "/lg recat $transactionId"), Button("↩️ 그대로", "/lg items $transactionId")),
    )

    /** 고르는 순서대로 대분류 */
    fun majors(choices: List<Category>): List<String> = choices.map { it.major }.distinct()

    fun manual(result: ManualResult): String = buildString {
        append("${result.merchant} ${result.amount.money("KRW")}")
        result.items.forEach { append("\n${item(it)}") }
        if (result.tags.isNotEmpty()) append("\n${LedgerTagFormats.labels(result.tags).trim()} 태그를 붙였다옹")
    }

    /** 텔레그램 메시지 한도(4096자) 안에 들어가게 보여 줄 결제 수 */
    private const val MAX_LIST = 40

    /** 결제 목록: 합계(취소 뺀 원화) · 한 줄에 결제 하나와 답 */
    fun transactions(title: String, list: List<TransactionView>): String = buildString {
        if (list.isEmpty()) {
            append("🧾 $title 결제가 없다옹")
            return@buildString
        }
        val live = list.filter { it.canceledAt == null }
        // 외화는 결제일 환율로 환산한 원화 금액으로 더한다. 아직 환산 전이면 따로 적는다
        val inKrw = live.filter { it.amountKrw != null }
        append("🧾 $title 결제 ${live.size}건 · 합계 ${inKrw.sumOf { it.amountKrw!! }.money("KRW")}")
        if (inKrw.any { it.currency != "KRW" }) append(" (외화 환산 포함)")
        live.filter { it.amountKrw == null }.groupBy { it.currency }.forEach { (currency, items) -> append(" + ${items.sumOf { it.amount }.money(currency)} (환산 전)") }
        append(subtotals(inKrw))
        appendLine()

        list.take(MAX_LIST).forEach {
            append("\n${it.paidAt.format(TIME)} ${it.merchant ?: "(가맹점 모름)"} ${withKrw(it.amount, it.currency, it.amountKrw)}")
            if (it.canceledAt != null) append(" (취소)")
            append(LedgerTagFormats.labels(it.tags))
            when {
                it.items.isNotEmpty() -> append(" → ${it.items.joinToString(", ") { item -> item.name }.ellipsis(30)} (${it.category?.label ?: "-"})")
                it.questionStatus == LedgerQuestionStatus.ANSWERED -> append(" → ${it.answer?.ellipsis(30)}")
                it.questionStatus?.open == true -> append(" → ❔")
            }
        }
        if (list.size > MAX_LIST) append("\n… 외 ${list.size - MAX_LIST}건")
    }

    /**
     * 대분류별 소계 (원화, 결제의 대표 분류 기준). 소분류가 있으면 괄호로.
     * "\n식비 21,000원 (배달 21,000원) · 구독 5,000원 · 미분류 3,000원"
     */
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

    /** 분류 목록: 한 줄에 대분류 하나와 그 소분류 */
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

    /** 질문 목록 (최근 것부터, 상태 · 답 포함) */
    fun questionList(questions: List<QuestionView>, status: LedgerQuestionStatus?, limit: Int): String = buildString {
        append("❓ 질문${status?.let { " ($it)" } ?: ""} 최근 ${minOf(limit, questions.size)}건")
        if (questions.isEmpty()) append("\n없다옹")
        questions.take(limit).forEach { q ->
            append("\n#${q.id} ${q.paidAt.format(TIME)} ${payment(q)} · ${q.status}")
            q.answer?.let { append("\n   └ ").append(it.ellipsis(CHOICE_LENGTH * 2)) }
        }
    }

    /** 폰에서 받은 알림 원문 (최근 것부터) */
    fun rawMessages(list: List<RawMessageView>, status: LedgerParseStatus?, limit: Int): String = buildString {
        append("📨 알림 원문${status?.let { " ($it)" } ?: ""} 최근 ${minOf(limit, list.size)}건")
        if (list.isEmpty()) append("\n없다옹")
        list.take(limit).forEach { append("\n\n").append(rawMessage(it)) }
    }

    /** 원문 하나: id · 받은 시각 · 앱 · 상태 (사유), 다음 줄에 본문 */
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

    /** 취소로 표시한 결제: 되돌리기 버튼 */
    fun canceledButtons(transactionId: Long): List<List<Button>> = buttons(listOf(Button("↩️ 취소 되돌리기", "/lg uncancel $transactionId")))

    private const val RAW_BODY_LENGTH = 120
}
