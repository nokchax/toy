package com.nokchax.toy.internal.mcp

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterType
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.ingest.ReprocessResult
import com.nokchax.toy.common.ledger.item.DeletedPayment
import com.nokchax.toy.common.ledger.item.LedgerItemService
import com.nokchax.toy.common.ledger.item.NewItem
import com.nokchax.toy.common.ledger.item.PaymentItems
import com.nokchax.toy.common.ledger.query.LedgerQueryService
import com.nokchax.toy.common.ledger.query.RawMessageView
import com.nokchax.toy.common.ledger.query.TransactionView
import com.nokchax.toy.common.ledger.question.LedgerQuestionService
import com.nokchax.toy.common.ledger.question.QuestionView
import com.nokchax.toy.common.ledger.summary.LedgerSummaryService
import com.nokchax.toy.common.ledger.summary.MonthReport
import com.nokchax.toy.common.ledger.summary.Overview
import com.nokchax.toy.common.ledger.tag.LedgerTagService
import com.nokchax.toy.common.ledger.tag.TagReport
import com.nokchax.toy.common.ledger.tag.TagSummary
import com.nokchax.toy.common.ledger.tag.TagView
import com.nokchax.toy.common.ledger.template.ApprovedTemplate
import com.nokchax.toy.common.ledger.template.FilterView
import com.nokchax.toy.common.ledger.template.LedgerFilterService
import com.nokchax.toy.common.ledger.template.LedgerTemplateService
import com.nokchax.toy.common.ledger.template.ProposalView
import com.nokchax.toy.common.ledger.template.TemplateView
import com.nokchax.toy.common.ledger.withdrawal.LedgerWithdrawalService
import com.nokchax.toy.common.ledger.withdrawal.WithdrawalTarget
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.format.DateTimeParseException

/** 가계부 MCP 도구: 받은 알림 원문 · 결제 조회, 분류 바꾸기, 파서를 고친 뒤 다시 처리. DB 를 직접 고치지 않고 이 도구로 고친다 */
@Component
class LedgerTools(
    private val queryService: LedgerQueryService,
    private val ingestService: LedgerIngestService,
    private val questionService: LedgerQuestionService,
    private val summaryService: LedgerSummaryService,
    private val categoryService: LedgerCategoryService,
    private val itemService: LedgerItemService,
    private val tagService: LedgerTagService,
    private val withdrawalService: LedgerWithdrawalService,
    private val templateService: LedgerTemplateService,
    private val filterService: LedgerFilterService,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @McpTool(name = "ledger_withdrawals", description = "은행 출금 알림을 결제로 넣는 상대 목록 (알림의 받는 쪽, 가계부에 보일 이름, 분류). 여기 없는 상대의 출금은 원문만 남는다")
    fun withdrawals(): List<WithdrawalTarget> = withdrawalService.list(chatId)

    @McpTool(
        name = "ledger_record_withdrawals",
        description = "이 상대로 나가는 은행 출금 알림을 결제로 넣게 한다 (전세대출 이자, 월세 등). 정한 이름 · 분류로 묻지 않고 넣는다. " +
            "이미 받은 출금 알림은 reprocess_ledger 로 다시 처리하면 결제가 된다 (같은 출금을 직접 적어 둔 결제가 있으면 먼저 지운다). 사람이 부탁했을 때만 부른다",
    )
    fun recordWithdrawals(
        @McpToolParam(description = "출금 알림에 찍힌 받는 쪽 그대로 (사람 이름 또는 계좌번호. ledger_raw_messages 의 출금 원문에서 \"금액원\" 뒤)") counterparty: String,
        @McpToolParam(description = "ledger_categories 의 이름 하나 (예: \"주거/통신 > 월세\")") category: String,
        @McpToolParam(description = "가계부에 보일 이름 (예: \"월세\"). 없으면 받는 쪽 그대로", required = false) name: String?,
    ): WithdrawalTarget = withdrawalService.add(chatId, counterparty, name, category)

    @McpTool(name = "ledger_stop_withdrawals", description = "이 상대의 출금을 더는 결제로 넣지 않는다 (이미 넣은 결제는 그대로). 사람이 부탁했을 때만 부른다")
    fun stopWithdrawals(
        @McpToolParam(description = "ledger_withdrawals 의 counterparty") counterparty: String,
    ): WithdrawalTarget = withdrawalService.remove(chatId, counterparty)

    @McpTool(
        name = "ledger_raw_messages",
        description = "폰에서 받은 결제 알림 원문 최근 100개 (보낸 앱, 원문, 처리 상태, 실패 · 무시 사유). 파서가 못 읽은 형식을 찾을 때 FAILED 로 본다",
    )
    fun rawMessages(
        @McpToolParam(description = "PENDING(처리 전) / PARSED(결제로 만듦) / IGNORED(결제 아님) / FAILED(못 읽음). 없으면 전체", required = false) status: LedgerParseStatus?,
    ): List<RawMessageView> = queryService.rawMessages(chatId, status)

    @McpTool(name = "ledger_transactions", description = "알림에서 만든 결제 목록 (시각, 금액, 통화, 가맹점, 결제수단, 할부, 취소 시각, 질문 상태, 답). 최근 것부터 최대 500개")
    fun transactions(
        @McpToolParam(description = "최근 며칠. 기본 30", required = false) days: Long?,
    ): List<TransactionView> = queryService.transactions(chatId, ZonedDateTime.now(clock).minusDays(days ?: 30))

    @McpTool(
        name = "ledger_questions",
        description = "봇이 결제마다 보낸 '무엇을 샀는지' 질문과 받은 답. 최근 100개 (가맹점, 금액, 결제 시각, 상태, 답 원문)",
    )
    fun questions(
        @McpToolParam(description = "WAITING(보내기 전) / ASKED(답 기다림) / ANSWERED / SKIPPED / CANCELED. 없으면 전체", required = false) status: LedgerQuestionStatus?,
    ): List<QuestionView> = questionService.questions(chatId, status)

    @McpTool(
        name = "ledger_summary",
        description = "소비 요약 (원화, 취소 제외): 오늘 · 이번 주(월요일부터) · 이번 달 합계, 지난달 같은 기간 합계, 이번 달 대분류별 금액 · 비율과 소분류",
    )
    fun summary(): Overview = summaryService.overview(chatId, ZonedDateTime.now(clock))

    @McpTool(name = "ledger_month_report", description = "한 달 결산: 합계 · 건수 · 하루 평균, 지난달 합계, 분류별 금액 · 비율, 많이 쓴 가맹점 5곳")
    fun monthReport(
        @McpToolParam(description = "yyyy-MM (예: 2026-11). 없으면 이번 달", required = false) month: String?,
    ): MonthReport = summaryService.monthReport(chatId, month?.let { YearMonth.parse(it) } ?: YearMonth.now(clock))

    @McpTool(name = "ledger_categories", description = "가계부 분류 목록 (\"대분류 > 소분류\" 또는 소분류 없는 \"대분류\"). ledger_recategorize 에 이 이름을 그대로 넘긴다")
    fun categories(): List<String> = categoryService.choices(chatId).map { it.label }

    @McpTool(
        name = "ledger_recategorize",
        description = "결제 하나의 분류를 바꾼다 (그 결제의 품목도 모두 같은 분류로). 사람이 바꿔 달라고 했을 때만 부른다. 바꾼 뒤 결제 · 품목을 돌려준다",
    )
    fun recategorize(
        @McpToolParam(description = "결제 id (ledger_transactions 의 id)") transactionId: Long,
        @McpToolParam(description = "ledger_categories 의 이름 하나 (예: \"생활용품 > 필기구\", \"보험\")") category: String,
    ): PaymentItems {
        val wanted = Category.parse(category)
        val choices = categoryService.choices(chatId)
        if (wanted !in choices) botError("없는 분류다옹: $category (ledger_categories 에서 골라줘라옹)")
        return itemService.recategorize(chatId, transactionId, wanted)
    }

    @McpTool(
        name = "ledger_edit_payment",
        description = "결제 하나의 가게(사용처) · 결제수단을 고친다. 넘긴 것만 바꾼다. 가게는 그 이름의 가게로 옮기고 (없으면 새로), 분류가 없는 결제면 그 가게가 기억한 분류가 들어간다. " +
            "무엇을 샀는지(품목 · 용도)는 여기가 아니라 ledger_update_items 로 고친다. 사람이 바꿔 달라고 했을 때만 부른다. 바꾼 뒤 결제 · 품목을 돌려준다",
    )
    fun editPayment(
        @McpToolParam(description = "결제 id (ledger_transactions 의 id)") transactionId: Long,
        @McpToolParam(description = "새 가게 이름 (예: \"풍덕천주유소\"). 안 바꾸면 비운다", required = false) merchant: String?,
        @McpToolParam(description = "새 결제수단 (예: \"현금\", \"신한카드(1234)\", 32자까지). 안 바꾸면 비우고, \"\" 를 주면 지운다", required = false) paymentMethod: String?,
    ): PaymentItems = itemService.editPayment(chatId, transactionId, merchant, paymentMethod)

    @McpTool(
        name = "ledger_update_items",
        description = "결제 하나의 품목을 통째로 바꾼다 (이름 · 수량 · 금액 · 분류 · 메모). 이름 · 개당 금액 · 분류 · 메모가 같은 품목은 한 줄로 합쳐진다. " +
            "대표 분류는 금액이 가장 큰 품목의 분류. 사람이 고쳐 달라고 했을 때만 부른다. 바꾼 뒤 결제 · 품목을 돌려준다",
    )
    fun updateItems(
        @McpToolParam(description = "결제 id (ledger_transactions 의 id)") transactionId: Long,
        @McpToolParam(description = "새 품목 목록 (하나 이상). 지금 품목은 모두 지워지고 이 목록으로 바뀐다") items: List<ItemInput>,
    ): PaymentItems = itemService.revise(chatId, transactionId, newItems(items))

    @McpTool(
        name = "ledger_answer_question",
        description = "봇이 보낸 '무엇을 샀는지' 질문에 답을 단다 (답을 기다리는 질문만: ledger_questions 의 ASKED · WAITING). " +
            "답은 사람이 쓴 말 그대로 넘긴다. 봇이 10초 안에 품목 · 분류로 정리해 질문 메시지를 바꾼다",
    )
    fun answerQuestion(
        @McpToolParam(description = "질문 id (ledger_questions 의 id)") questionId: Long,
        @McpToolParam(description = "사람이 한 답 (예: \"아아랑 샌드위치\")") answer: String,
    ): QuestionView = questionService.answerQuestion(chatId, questionId, answer, ZonedDateTime.now(clock))

    @McpTool(
        name = "ledger_add_manual",
        description = "카드 알림이 오지 않은 지출(현금 등)을 직접 기록한다: 가게 · 총액 · 품목. 분류는 ledger_categories 의 이름. 시각은 지금. 만든 결제 · 품목을 돌려준다",
    )
    fun addManual(
        @McpToolParam(description = "가게 이름 (모르면 품목을 대표하는 짧은 말)") merchant: String,
        @McpToolParam(description = "총액 (원)") amount: BigDecimal,
        @McpToolParam(description = "품목 목록 (하나 이상)") items: List<ItemInput>,
    ): PaymentItems {
        if (amount.signum() <= 0) botError("금액은 0보다 커야 한다옹")
        val result = itemService.createManual(chatId, merchant, amount, newItems(items), ZonedDateTime.now(clock))
        return itemService.paymentItems(chatId, result.transactionId)
    }

    /** 품목 입력 → 저장할 품목. 분류는 목록에 있는 이름만 */
    private fun newItems(items: List<ItemInput>): List<NewItem> {
        if (items.isEmpty()) botError("품목이 하나는 있어야 한다옹")
        val choices = categoryService.choices(chatId)
        return items.map {
            val category = Category.parse(it.category)
            if (category !in choices) botError("없는 분류다옹: ${it.category} (ledger_categories 에서 골라줘라옹)")
            NewItem(it.name, it.quantity ?: 1, it.amount, category, it.memo)
        }
    }

    @McpTool(
        name = "ledger_cancel_transaction",
        description = "결제를 취소로 표시한다 (목록에는 취소로 남고 합계에서 빠진다. 답하지 않은 질문은 닫힌다). 카드 취소 문자가 안 왔을 때 등. 결제가 아닌 알림이면 ledger_delete_transaction. ledger_restore_transaction 으로 되돌린다",
    )
    fun cancelTransaction(
        @McpToolParam(description = "결제 id (ledger_transactions 의 id)") transactionId: Long,
    ): PaymentItems = itemService.cancel(chatId, transactionId, ZonedDateTime.now(clock))

    @McpTool(
        name = "ledger_delete_transaction",
        description = "결제가 아닌 알림이 결제로 들어왔을 때 아예 지운다 (결제 · 품목 · 질문 · 주문 연결). 목록 · 합계 어디에도 안 남는다. " +
            "알림 원문은 DISMISSED 로 남아 다시 처리되지 않고, ledger_restore_deleted 로 되돌린다 (직접 적은 결제는 못 되돌림). " +
            "카드사가 취소한 결제는 지우지 말고 그대로 둔다. 사람이 지워 달라고 했을 때만 부른다",
    )
    fun deleteTransaction(
        @McpToolParam(description = "결제 id (ledger_transactions 의 id)") transactionId: Long,
    ): DeletedPayment = itemService.delete(chatId, transactionId)

    @McpTool(name = "ledger_restore_deleted", description = "ledger_delete_transaction 으로 지운 결제를 알림 원문을 다시 처리해 되살린다 (새 결제 id, 질문도 다시 나간다)")
    fun restoreDeleted(
        @McpToolParam(description = "지운 결제의 알림 원문 id (ledger_raw_messages 의 id, 상태 DISMISSED)") rawMessageId: Long,
    ): PaymentItems {
        val transactionId = ingestService.restoreDismissed(chatId, rawMessageId) ?: botError("원문을 다시 처리했지만 결제가 되지 않았다옹 (지금 파서로는 결제가 아님)")
        return itemService.paymentItems(chatId, transactionId)
    }

    @McpTool(
        name = "ledger_add_raw_message",
        description = "폰이 보내지 못한 알림(캡처 등)을 원문으로 옮겨 넣는다. 폰 알림과 똑같이 처리한다: 결제 알림이면 결제 · 질문이 생기고, " +
            "입출금 알림처럼 결제가 아니면 IGNORED 로 원문만 남는다. 저장한 원문을 돌려준다. 사람이 부탁했을 때만 부른다",
    )
    fun addRawMessage(
        @McpToolParam(description = "알림 내용 그대로 (제목 · 본문, 줄바꿈 포함)") body: String,
        @McpToolParam(description = "알림을 보낸 앱 (예: 신한 SOL). 없으면 비운다", required = false) sender: String?,
        @McpToolParam(description = "받은 시각 \"yyyy-MM-dd HH:mm\" 또는 \"MM-dd HH:mm\" (한국 시간). 없으면 지금", required = false) receivedAt: String?,
    ): RawMessageView = ingestService.addRawMessage(chatId, sender, body, receivedAt)

    @McpTool(name = "ledger_restore_transaction", description = "ledger_cancel_transaction 으로 잘못 취소한 결제를 되살린다. 닫힌 질문은 그대로라 필요하면 ledger_reask 를 부른다")
    fun restoreTransaction(
        @McpToolParam(description = "결제 id (ledger_transactions 의 id)") transactionId: Long,
    ): PaymentItems = itemService.restore(chatId, transactionId)

    @McpTool(
        name = "ledger_reask",
        description = "결제에 대해 봇이 텔레그램으로 '무엇을 샀는지' 다시 묻게 한다 (답했거나 건너뛴 질문도, 질문이 없던 결제도). 새 답이 오면 품목을 다시 만든다. 사람이 부탁했을 때만 부른다",
    )
    fun reask(
        @McpToolParam(description = "결제 id (ledger_transactions 의 id)") transactionId: Long,
    ): QuestionView = questionService.reask(chatId, transactionId, ZonedDateTime.now(clock))

    @McpTool(name = "ledger_skip_question", description = "답을 기다리는 질문을 건너뛴다 (품목 없이 둔다). ledger_reask 로 다시 물을 수 있다")
    fun skipQuestion(
        @McpToolParam(description = "질문 id (ledger_questions 의 id)") questionId: Long,
    ): QuestionView = questionService.skip(chatId, questionId)

    @McpTool(name = "ledger_never_ask", description = "그 질문의 가게는 앞으로 묻지 않는다 (지금 질문도 건너뜀). 교통 · 구독처럼 늘 같은 결제에 쓴다. 사람이 부탁했을 때만 부른다")
    fun neverAsk(
        @McpToolParam(description = "질문 id (ledger_questions 의 id)") questionId: Long,
    ): QuestionView = questionService.neverAsk(chatId, questionId)

    @McpTool(name = "ledger_add_category", description = "분류 추가 (대분류만, 또는 대분류 > 소분류). 바뀐 분류 목록을 돌려준다")
    fun addCategory(
        @McpToolParam(description = "대분류 (예: 식비)") major: String,
        @McpToolParam(description = "소분류 (예: 배달). 없으면 대분류만", required = false) minor: String?,
    ): List<String> {
        categoryService.add(chatId, major, minor)
        return categoryService.list(chatId).map { it.label }
    }

    @McpTool(
        name = "ledger_delete_category",
        description = "분류 삭제. 그 분류의 품목 · 결제는 옮긴다 (소분류 → 같은 대분류의 '기타' 또는 대분류, 대분류 → '기타'). 사람이 지워 달라고 했을 때만 부른다. 옮긴 분류를 돌려준다",
    )
    fun deleteCategory(
        @McpToolParam(description = "대분류") major: String,
        @McpToolParam(description = "소분류. 없으면 대분류 전체", required = false) minor: String?,
    ): String = categoryService.remove(chatId, major, minor).label

    @McpTool(name = "ledger_tags", description = "태그 목록 (여행처럼 분류와 상관없이 결제를 묶은 것). 이름 · 자동으로 붙일 기간 · 취소 뺀 원화 합계")
    fun tags(): List<TagSummary> = tagService.list(chatId)

    @McpTool(
        name = "ledger_tag_report",
        description = "태그 하나의 합계 · 분류별 · 날짜별 금액과 붙은 결제 전부(취소 포함, 시간순, 분류 포함). \"공주여행에서 밥값 얼마\" 처럼 물으면 payments 를 분류로 걸러 답한다",
    )
    fun tagReport(
        @McpToolParam(description = "태그 이름 (예: 공주여행)") name: String,
    ): TagReport = tagService.report(chatId, name)

    @McpTool(
        name = "ledger_create_tag",
        description = "태그를 만든다 (있으면 그대로). 기간을 주면 그 기간(결제일 기준, 한국 시간)의 결제에 붙이고, 앞으로 그 기간에 들어오는 결제(알림 · 직접 기록)에도 자동으로 붙는다. " +
            "이름에 띄어쓰기는 못 쓴다",
    )
    fun createTag(
        @McpToolParam(description = "태그 이름 (예: 공주여행)") name: String,
        @McpToolParam(description = "기간 시작일 yyyy-MM-dd. 없으면 기간 없이 만든다 (직접 붙인 결제만)", required = false) startsOn: String?,
        @McpToolParam(description = "기간 마지막 날 yyyy-MM-dd (포함). 없으면 시작일 하루", required = false) endsOn: String?,
    ): TagView = tagService.create(chatId, name, startsOn?.let { date(it) }, endsOn?.let { date(it) })

    @McpTool(name = "ledger_tag_transaction", description = "결제 하나에 태그를 붙인다. 없는 태그면 기간 없이 만든다")
    fun tagTransaction(
        @McpToolParam(description = "결제 id (ledger_transactions 의 id)") transactionId: Long,
        @McpToolParam(description = "태그 이름") name: String,
    ): TagView = tagService.attach(chatId, transactionId, name)

    @McpTool(name = "ledger_untag_transaction", description = "결제 하나에서 태그를 뗀다 (기간 안의 결제여도 다시 붙지 않는다). 여행과 상관없는 구독료 같은 것")
    fun untagTransaction(
        @McpToolParam(description = "결제 id") transactionId: Long,
        @McpToolParam(description = "태그 이름") name: String,
    ): TagView = tagService.detach(chatId, transactionId, name)

    @McpTool(name = "ledger_delete_tag", description = "태그를 지운다. 결제는 그대로 두고 태그만 떨어진다. 떨어진 결제 수를 돌려준다")
    fun deleteTag(
        @McpToolParam(description = "태그 이름") name: String,
    ): Int = tagService.delete(chatId, name)

    private fun date(text: String): LocalDate = try {
        LocalDate.parse(text.trim())
    } catch (_: DateTimeParseException) {
        botError("날짜는 yyyy-MM-dd 로 줘라옹: $text")
    }

    @McpTool(
        name = "reprocess_ledger",
        description = "결제로 만들지 못한 원문(PENDING · FAILED · IGNORED)을 지금 템플릿 · 필터로 다시 처리한다. 템플릿을 넣거나 고친 뒤 부른다. " +
            "여전히 맞는 템플릿이 없는 결제 알림은 PENDING 이 되고 bot 이 새 형식 초안을 다시 묻는다",
    )
    fun reprocess(): ReprocessResult = ingestService.reprocess(chatId)

    @McpTool(
        name = "ledger_templates",
        description = "알림 템플릿(맞춰 보는 순서대로) · 필터 · 사람의 답을 기다리는 새 형식 초안. 알림 원문은 필터를 모두 통과한 뒤 처음 맞은 템플릿으로 읽는다",
    )
    fun templates(): TemplateOverview = TemplateOverview(templateService.templates(), filterService.filters(), templateService.openProposals(chatId))

    @McpTool(
        name = "ledger_add_template",
        description = "알림 템플릿을 직접 넣는다 (맞춰 보는 순서는 맨 뒤). 문법: 원문을 그대로 쓰고 바뀌는 부분만 {amount} {merchant} {paymentMethod} {installments} {datetime} {currency} {영문이름} 로, " +
            "버릴 부분은 {*} (줄바꿈 포함 아무 글자). 공백 · 줄바꿈은 공백 하나 이상과 맞고, 원문 전체가 맞아야 한다. 사람이 부탁했을 때만 부른다",
    )
    fun addTemplate(
        @McpToolParam(description = "사람이 알아볼 이름 (예: \"하나카드 체크승인 문자\")") name: String,
        @McpToolParam(description = "템플릿 (예: \"{*}하나{card}체크승인 {*} {amount}원{*}{datetime} {merchant}\")") pattern: String,
        @McpToolParam(description = "결제 알림이면 true, 무시할 알림이면 false") isPayment: Boolean,
        @McpToolParam(
            description = "고정값 · 조합, 한 줄에 key=value (key: merchant, paymentMethod, currency, kind, installments, withdrawal, amount, datetime). 예: \"paymentMethod=하나카드({card})\\nkind=CANCEL\"",
            required = false,
        ) fieldMappings: String?,
        @McpToolParam(description = "이 템플릿과 맞아야 하는 원문 예시 (안 맞으면 넣지 않는다)", required = false) sample: String?,
    ): TemplateView = templateService.addTemplate(name, pattern, fieldMappings, isPayment, sample)

    @McpTool(name = "ledger_delete_template", description = "알림 템플릿을 지운다. 이미 만든 결제는 그대로. 사람이 부탁했을 때만 부른다")
    fun deleteTemplate(
        @McpToolParam(description = "ledger_templates 의 템플릿 id") id: Long,
    ): TemplateView = templateService.deleteTemplate(id)

    @McpTool(
        name = "ledger_answer_template",
        description = "새 형식 템플릿 초안에 답한다 (봇의 예/아니오 버튼과 같다). 승인하면 템플릿으로 저장하고 기다리던 원문을 다시 처리, 거절하면 원문을 IGNORED 로. 사람이 답을 정했을 때만 부른다",
    )
    fun answerTemplate(
        @McpToolParam(description = "ledger_templates 의 초안 id") proposalId: Long,
        @McpToolParam(description = "true 면 추가, false 면 무시") approve: Boolean,
    ): TemplateAnswer = if (approve) TemplateAnswer(approved = templateService.approve(chatId, proposalId)) else TemplateAnswer(rejected = templateService.reject(chatId, proposalId))

    /** 승인했으면 approved, 거절했으면 rejected */
    data class TemplateAnswer(
        val approved: ApprovedTemplate? = null,
        val rejected: ProposalView? = null,
    )

    @McpTool(
        name = "ledger_set_filter",
        description = "템플릿 앞의 보낸 앱 필터를 바꾼다. SENDER: 목록에 있는 앱의 알림만 받는다, SENDER_EXCLUDE: 목록에 있는 앱의 알림은 무시한다. " +
            "보낸 앱이 없는(직접 넣은) 알림은 통과한다. 빈 목록이면 그 필터를 지운다. 사람이 부탁했을 때만 부른다",
    )
    fun setFilter(
        @McpToolParam(description = "SENDER 또는 SENDER_EXCLUDE") type: LedgerNotificationFilterType,
        @McpToolParam(description = "앱 패키지 이름 목록 (예: [\"com.samsung.android.spay\"]). 지금 목록을 바꾸므로 남길 앱도 모두 넣는다") values: List<String>,
    ): FilterView? = filterService.setFilter(type, values)

    data class TemplateOverview(
        val templates: List<TemplateView>,
        val filters: List<FilterView>,
        val openProposals: List<ProposalView>,
    )

    /** ledger_update_items 의 품목 하나 */
    data class ItemInput(
        @field:McpToolParam(description = "품목 이름") val name: String,
        @field:McpToolParam(description = "수량. 없으면 1", required = false) val quantity: Int?,
        @field:McpToolParam(description = "이 품목에 쓴 금액 (수량만큼 합친 금액). 모르면 비운다", required = false) val amount: BigDecimal?,
        @field:McpToolParam(description = "ledger_categories 의 이름 하나 (예: \"생활용품 > 필기구\")") val category: String,
        @field:McpToolParam(description = "메모", required = false) val memo: String?,
    )
}
