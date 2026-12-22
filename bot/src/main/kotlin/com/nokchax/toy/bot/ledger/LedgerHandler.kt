package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.calendar.CalendarArgs
import com.nokchax.toy.bot.command.BotCommand
import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.bot.command.CommandHandler
import com.nokchax.toy.bot.command.SubCommand
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterType
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.function.today
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.item.LedgerItemService
import com.nokchax.toy.common.ledger.item.LedgerPaymentService
import com.nokchax.toy.common.ledger.item.PaymentItems
import com.nokchax.toy.common.ledger.query.LedgerQueryService
import com.nokchax.toy.common.ledger.question.LedgerQuestionService
import com.nokchax.toy.common.ledger.question.QuestionView
import com.nokchax.toy.common.ledger.summary.LedgerSummaryService
import com.nokchax.toy.common.ledger.tag.LedgerTagService
import com.nokchax.toy.common.ledger.template.LedgerFilterService
import com.nokchax.toy.common.ledger.template.LedgerTemplateService
import com.nokchax.toy.common.ledger.withdrawal.LedgerWithdrawalService
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.YearMonth
import java.time.temporal.ChronoUnit

@Component
@BotCommand("ledger", aliases = ["lg"], description = "가계부")
class LedgerHandler(
    private val questionService: LedgerQuestionService,
    private val queryService: LedgerQueryService,
    private val categoryService: LedgerCategoryService,
    private val itemService: LedgerItemService,
    private val paymentService: LedgerPaymentService,
    private val summaryService: LedgerSummaryService,
    private val ingestService: LedgerIngestService,
    private val answerActions: LedgerAnswerActions,
    private val agentAnswerer: AgentAnswerer,
    private val tagService: LedgerTagService,
    private val withdrawalService: LedgerWithdrawalService,
    private val templateService: LedgerTemplateService,
    private val filterService: LedgerFilterService,
    private val clock: Clock,
) : CommandHandler {

    @SubCommand("", usage = "/ledger", description = "오늘 · 이번 달 합계와 답을 기다리는 결제")
    fun open(request: BotRequest): TextResponse {
        val headline = LedgerSummaryFormats.headline(summaryService.overview(request.chatId, clock.now()))
        return TextResponse("$headline\n\n${LedgerListFormats.openList(questionService.openQuestions(request.chatId))}")
    }

    @SubCommand("sum", aliases = ["s", "summary"], usage = "/ledger sum", description = "오늘 · 이번 주 · 이번 달, 지난달 대비, 분류별 비중")
    fun summary(request: BotRequest) = TextResponse(LedgerSummaryFormats.overview(summaryService.overview(request.chatId, clock.now())))

    @SubCommand("month", aliases = ["m"], usage = MONTH_USAGE, description = "한 달 결산 (없으면 이번 달)")
    fun month(request: BotRequest): TextResponse {
        val today = clock.today()
        val month = parseMonth(request.arg(0), YearMonth.from(today)) ?: botError(MONTH_USAGE)
        return TextResponse(LedgerSummaryFormats.monthReport(summaryService.monthReport(request.chatId, month, today)))
    }

    @SubCommand("list", aliases = ["ls", "l"], usage = "/ledger list [일수]", description = "이번 달 결제 (일수를 주면 최근 며칠)")
    fun list(request: BotRequest): TextResponse {
        val days = request.arg(0)?.toLongOrNull()
        val today = clock.now().truncatedTo(ChronoUnit.DAYS)
        val title = if (days == null) "${today.monthValue}월" else "최근 ${days}일"
        val since = if (days == null) today.withDayOfMonth(1) else today.minusDays(days)
        return TextResponse(LedgerListFormats.transactions(title, queryService.transactions(request.chatId, since)))
    }

    @SubCommand(
        "cat",
        aliases = ["category"],
        usage = "/ledger cat [add|del <대분류> [소분류]]",
        description = "분류 보기 · 추가 · 삭제",
    )
    fun category(request: BotRequest): TextResponse = when (request.arg(0)?.lowercase()) {
        null, "list", "ls" -> TextResponse(categoryList(request.chatId))
        "add", "a" -> addCategory(request)
        "del", "delete", "rm" -> removeCategory(request)
        else -> botError(CATEGORY_EDIT_USAGE)
    }

    @SubCommand("pick", usage = PICK_USAGE, description = "최근 답 고르기 (버튼)")
    fun pick(request: BotRequest): TextResponse {
        val number = request.arg(1, PICK_USAGE).toIntOrNull() ?: botError(PICK_USAGE)
        return closed(questionService.pick(request.chatId, request.longArg(0, PICK_USAGE), number, clock.now()))
    }

    @SubCommand("skip", usage = SKIP_USAGE, description = "건너뛰기 (버튼)")
    fun skip(request: BotRequest) = closed(questionService.skip(request.chatId, request.longArg(0, SKIP_USAGE)))

    @SubCommand("never", usage = NEVER_USAGE, description = "이 가게는 안 묻기 (버튼)")
    fun never(request: BotRequest): TextResponse {
        val question = questionService.neverAsk(request.chatId, request.longArg(0, NEVER_USAGE))
        return TextResponse("${LedgerFormats.closed(question)}\n🔕 ${question.merchant} 은(는) 앞으로 묻지 않는다옹")
    }

    @SubCommand("recat", usage = RECATEGORIZE_USAGE, description = "분류 바꾸기 (버튼)")
    fun recategorize(request: BotRequest): TextResponse {
        val payment = itemService.paymentItems(request.chatId, request.longArg(0, RECATEGORIZE_USAGE))
        val choices = categoryService.choices(request.chatId)
        val picker = LedgerCategoryFormats.categoryPicker(payment)
        val majorNo = request.arg(1) ?: return TextResponse(picker, LedgerCategoryFormats.majorButtons(payment.transactionId, choices, payment.category))
        val major = LedgerCategoryFormats.majors(choices).numbered(majorNo, RECATEGORIZE_USAGE)
        return TextResponse("$picker\n\n$major 의 어느 분류일까옹?", LedgerCategoryFormats.minorButtons(payment.transactionId, major, choices, payment.category))
    }

    @SubCommand("setcat", usage = SET_CATEGORY_USAGE, description = "분류 고르기 (버튼)")
    fun setCategory(request: BotRequest): TextResponse {
        val transactionId = request.longArg(0, SET_CATEGORY_USAGE)
        val number = request.arg(1, SET_CATEGORY_USAGE)
        val category = categoryService.choices(request.chatId).numbered(number, SET_CATEGORY_USAGE)
        return paymentReply(paymentService.recategorize(request.chatId, transactionId, category), "🏷 분류를 바꿨다옹")
    }

    @SubCommand("edit", aliases = ["e"], usage = EDIT_USAGE, description = "결제의 가게 · 결제수단 고치기 (결제수단 - 는 지우기)")
    fun edit(request: BotRequest): TextResponse {
        val transactionId = request.longArg(0, EDIT_USAGE)
        val value = request.rest(2, EDIT_USAGE)
        val field = PaymentField.from(request.arg(1, EDIT_USAGE)) ?: botError(EDIT_USAGE)
        val edited = field.edit(paymentService, request.chatId, transactionId, value)
        return paymentReply(edited, "✏️ ${field.changed(edited)}")
    }

    @SubCommand("items", usage = ITEMS_USAGE, description = "결제 품목 보기")
    fun items(request: BotRequest): TextResponse {
        val payment = itemService.paymentItems(request.chatId, request.longArg(0, ITEMS_USAGE))
        return TextResponse(LedgerFormats.paymentItems(payment), LedgerFormats.itemButtons(payment.transactionId))
    }

    @SubCommand("del", aliases = ["delete", "rm"], usage = DELETE_USAGE, description = "결제 아예 지우기 (결제가 아닌 알림 등). 한 번 더 묻는다")
    fun delete(request: BotRequest): TextResponse {
        val payment = itemService.paymentItems(request.chatId, request.longArg(0, DELETE_USAGE))
        return TextResponse(LedgerFormats.deleteConfirm(payment), LedgerFormats.deleteConfirmButtons(payment.transactionId))
    }

    @SubCommand("delok", usage = DELETE_OK_USAGE, description = "결제 지우기 확인 (버튼)")
    fun deleteConfirmed(request: BotRequest): TextResponse {
        val deleted = paymentService.delete(request.chatId, request.longArg(0, DELETE_OK_USAGE))
        return TextResponse(LedgerFormats.deleted(deleted), LedgerFormats.deletedButtons(deleted))
    }

    @SubCommand("undel", usage = UNDELETE_USAGE, description = "지운 결제 되돌리기 (버튼). 알림 원문을 다시 처리해 결제를 새로 만든다")
    fun undelete(request: BotRequest): TextResponse {
        val transactionId = ingestService.restoreDismissed(request.chatId, request.longArg(0, UNDELETE_USAGE))
            ?: botError("원문을 다시 처리했지만 결제가 되지 않았다옹 (지금 파서로는 결제가 아님)")
        val payment = itemService.paymentItems(request.chatId, transactionId)
        return paymentReply(payment, "↩️ 되돌렸다옹 (다시 묻는다옹)")
    }

    @SubCommand("add", aliases = ["a"], usage = "/ledger add <글>", description = "카드 알림 없는 지출 직접 기록 (예: /lg add 점심 김치찌개 9000원)")
    fun addManual(request: BotRequest): TextResponse {
        val outcome = answerActions.recordManual(request.chatId, request.rest(0, "/ledger add <글> (예: /lg add 점심 김치찌개 9000원)"))
        return TextResponse(outcome.reply, outcome.buttons)
    }

    @SubCommand("cancel", usage = CANCEL_USAGE, description = "취소로 표시 (합계에서 빠짐. 카드 취소 문자가 안 왔을 때)")
    fun cancel(request: BotRequest): TextResponse {
        val transactionId = request.longArg(0, CANCEL_USAGE)
        val payment = paymentService.cancel(request.chatId, transactionId, clock.now())
        return paymentReply(payment, "🚫 취소로 표시했다옹", LedgerFormats.canceledButtons(transactionId))
    }

    @SubCommand("uncancel", usage = UNCANCEL_USAGE, description = "취소 표시 되돌리기")
    fun uncancel(request: BotRequest): TextResponse {
        val transactionId = request.longArg(0, UNCANCEL_USAGE)
        val payment = paymentService.restore(request.chatId, transactionId)
        return paymentReply(payment, "↩️ 취소를 되돌렸다옹 (다시 물으려면 /lg reask $transactionId)")
    }

    @SubCommand("reask", usage = REASK_USAGE, description = "그 결제를 다시 묻기 (답했거나 건너뛴 것도)")
    fun reask(request: BotRequest): String {
        val question = questionService.reask(request.chatId, request.longArg(0, REASK_USAGE), clock.now())
        return "❓ ${LedgerFormats.payment(question)} 다시 묻는다옹 (질문 #${question.id})"
    }

    @SubCommand("q", aliases = ["questions"], usage = QUESTIONS_USAGE, description = "질문과 답 최근 20건")
    fun questions(request: BotRequest): TextResponse {
        val status = request.arg(0)?.let { enumArg<LedgerQuestionStatus>(it, QUESTIONS_USAGE) }
        return TextResponse(LedgerListFormats.questionList(questionService.questions(request.chatId, status), status, LIST_LIMIT))
    }

    @SubCommand("raw", usage = RAW_USAGE, description = "폰에서 받은 알림 원문 최근 10건 (파서가 못 읽은 것은 FAILED)")
    fun raw(request: BotRequest): TextResponse {
        val status = request.arg(0)?.let { enumArg<LedgerParseStatus>(it, RAW_USAGE) }
        return TextResponse(LedgerListFormats.rawMessages(queryService.rawMessages(request.chatId, status), status, RAW_LIMIT))
    }

    @SubCommand("wd", aliases = ["withdraw"], usage = WD_USAGE, description = "출금 알림을 결제로 넣을 상대 (전세대출 이자 · 월세 등)")
    fun withdrawals(request: BotRequest): TextResponse = when (request.arg(0)?.lowercase()) {
        null -> TextResponse(LedgerListFormats.withdrawals(withdrawalService.list(request.chatId), WD_USAGE))
        "add" -> addWithdrawal(request)
        "rm", "del" -> removeWithdrawal(request)
        else -> botError(WD_USAGE)
    }

    @SubCommand("rawadd", usage = RAW_ADD_USAGE, description = "폰이 못 보낸 알림 원문 넣기 (결제면 결제가 되고, 아니면 원문만 남는다)")
    fun rawAdd(request: BotRequest): TextResponse {
        val raw = ingestService.addRawMessage(request.chatId, request.option("app"), request.rest(0, RAW_ADD_USAGE), request.option("at"))
        return TextResponse("📨 원문을 넣었다옹\n\n${LedgerListFormats.rawMessage(raw)}")
    }

    @SubCommand("tag", aliases = ["t"], usage = "/ledger tag [이름 [기간]|add|rm|del]", description = "태그 (여행처럼 결제 묶어 보기)")
    fun tag(request: BotRequest): TextResponse = when (request.arg(0)?.lowercase()) {
        null, "list", "ls" -> TextResponse(LedgerTagFormats.list(tagService.list(request.chatId)))
        "add", "a" -> attachTag(request)
        "rm", "remove" -> detachTag(request)
        "del", "delete" -> deleteTag(request)
        else -> if (request.arg(1) == null) tagReport(request) else setTagPeriod(request)
    }

    @SubCommand("tpl", aliases = ["template"], usage = TPL_USAGE, description = "알림 템플릿 목록 · 지우기")
    fun templates(request: BotRequest): TextResponse = when (request.arg(0)?.lowercase()) {
        null, "list", "ls" -> TextResponse(LedgerTemplateFormats.list(templateService.templates(), filterService.filters(), templateService.openProposals(request.chatId)))
        "del", "rm" -> deleteTemplate(request)
        else -> botError(TPL_USAGE)
    }

    @SubCommand("tplok", usage = TPL_OK_USAGE, description = "새 알림 형식 템플릿 추가 (버튼)")
    fun approveTemplate(request: BotRequest) = TextResponse(LedgerTemplateFormats.approved(templateService.approve(request.chatId, request.longArg(0, TPL_OK_USAGE))))

    @SubCommand("tplno", usage = TPL_NO_USAGE, description = "새 알림 형식 무시 (버튼)")
    fun rejectTemplate(request: BotRequest) = TextResponse(LedgerTemplateFormats.rejected(templateService.reject(request.chatId, request.longArg(0, TPL_NO_USAGE))))

    @SubCommand("filter", usage = FILTER_USAGE, description = "알림 필터 (받는 앱 · 거르는 앱)")
    fun filter(request: BotRequest): TextResponse {
        val typeArg = request.arg(0) ?: return TextResponse(LedgerTemplateFormats.filters(filterService.filters()))
        val type = enumArg<LedgerNotificationFilterType>(typeArg, FILTER_USAGE)
        val values = request.arg(1)?.let { request.rest(1, FILTER_USAGE).split(',', ' ').filter { it.isNotBlank() } } ?: emptyList()
        return TextResponse(LedgerTemplateFormats.filter(type.name, filterService.setFilter(type, values)))
    }

    @SubCommand("agentok", usage = AGENT_OK_USAGE, description = "Claude 가 하려는 작업 실행 (버튼)")
    fun agentApprove(request: BotRequest): TextResponse = agentDecision(request, approve = true)

    @SubCommand("agentno", usage = "/ledger agentno <확인 id>", description = "Claude 가 하려는 작업 그만 (버튼)")
    fun agentDeny(request: BotRequest): TextResponse = agentDecision(request, approve = false)

    private fun addCategory(request: BotRequest): TextResponse {
        val added = categoryService.add(request.chatId, request.arg(1, CATEGORY_EDIT_USAGE), request.arg(2))
        return TextResponse("🏷 ${added.label} 추가했다옹\n\n${categoryList(request.chatId)}")
    }

    private fun removeCategory(request: BotRequest): TextResponse {
        val removed = Category(request.arg(1, CATEGORY_EDIT_USAGE), request.arg(2))
        val movedTo = categoryService.remove(request.chatId, removed.major, removed.minor)
        return TextResponse("🏷 ${removed.label} 지웠다옹. 그 분류 품목은 ${movedTo.label} 로 옮겼다옹\n\n${categoryList(request.chatId)}")
    }

    private fun categoryList(chatId: Long): String = LedgerCategoryFormats.categories(categoryService.list(chatId))

    private fun addWithdrawal(request: BotRequest): TextResponse {
        val target = withdrawalService.add(request.chatId, request.arg(1, WD_USAGE), request.option("name"), request.rest(2, WD_USAGE))
        return TextResponse(LedgerListFormats.withdrawalAdded(target))
    }

    private fun removeWithdrawal(request: BotRequest): TextResponse {
        val removed = withdrawalService.remove(request.chatId, request.arg(1, WD_USAGE))
        return TextResponse("🏦 ${removed.counterparty} 출금은 이제 결제로 넣지 않는다옹 (넣은 결제는 그대로)")
    }

    private fun attachTag(request: BotRequest): TextResponse {
        val tag = tagService.attach(request.chatId, request.longArg(1, TAG_PAYMENT_USAGE), request.arg(2, TAG_PAYMENT_USAGE))
        return TextResponse(LedgerTagFormats.changed(tag, if (tag.added > 0) "붙였다옹" else "이미 붙어 있다옹"))
    }

    private fun detachTag(request: BotRequest): TextResponse {
        val tag = tagService.detach(request.chatId, request.longArg(1, TAG_PAYMENT_USAGE), request.arg(2, TAG_PAYMENT_USAGE))
        return TextResponse(LedgerTagFormats.changed(tag, "뗐다옹"))
    }

    private fun deleteTag(request: BotRequest): TextResponse {
        val name = request.arg(1, "/ledger tag del <태그>")
        val detached = tagService.delete(request.chatId, name)
        return TextResponse("🔖 $name 태그를 지웠다옹 (결제 ${detached}건은 그대로, 태그만 뗌)")
    }

    private fun tagReport(request: BotRequest) = TextResponse(LedgerTagFormats.report(tagService.report(request.chatId, request.arg(0, TAG_PERIOD_USAGE))))

    private fun setTagPeriod(request: BotRequest): TextResponse {
        val period = request.rest(1, TAG_PERIOD_USAGE).replace(" ", "")
        val (from, to) = CalendarArgs.dates(period, clock.today(), future = false) ?: botError(TAG_PERIOD_USAGE)
        val tag = tagService.create(request.chatId, request.arg(0, TAG_PERIOD_USAGE), from, to)
        return TextResponse(LedgerTagFormats.changed(tag, "기간을 정했다옹. 이미 있던 결제 ${tag.added}건에 붙였고, 새로 들어오는 결제에도 붙인다옹"))
    }

    private fun deleteTemplate(request: BotRequest): TextResponse {
        val template = templateService.deleteTemplate(request.longArg(1, TPL_USAGE))
        return TextResponse("🧩 템플릿 #${template.id} ${template.name} 를 지웠다옹 (만든 결제는 그대로)")
    }

    private fun agentDecision(request: BotRequest, approve: Boolean): TextResponse {
        val outcome = agentAnswerer.confirm(request.chatId, request.arg(0, AGENT_OK_USAGE), approve)
        return TextResponse(outcome.reply, outcome.buttons)
    }

    private fun closed(question: QuestionView) = TextResponse(LedgerFormats.closed(question), LedgerFormats.closedButtons(question))

    private fun paymentReply(payment: PaymentItems, note: String, buttons: List<List<Button>> = LedgerFormats.itemButtons(payment.transactionId)) = TextResponse("${LedgerFormats.paymentItems(payment)}\n$note", buttons)

    /** 버튼이 보낸 순번(1부터)으로 고른다. 그사이 목록이 바뀌었으면 다시 고르게 한다 */
    private fun <T> List<T>.numbered(number: String, usage: String): T = getOrNull((number.toIntOrNull() ?: botError(usage)) - 1) ?: botError("분류 목록이 바뀌었다옹. 다시 골라줘라옹")

    private inline fun <reified T : Enum<T>> enumArg(text: String, usage: String): T = enumValues<T>().firstOrNull { it.name.equals(text, ignoreCase = true) } ?: botError(usage)

    companion object {
        private const val LIST_LIMIT = 20
        private const val RAW_LIMIT = 10
        private const val MONTH_USAGE = "/ledger month [last|2026-11|11]"
        private const val PICK_USAGE = "/ledger pick <질문 id> <번호>"
        private const val SKIP_USAGE = "/ledger skip <질문 id>"
        private const val NEVER_USAGE = "/ledger never <질문 id>"
        private const val RECATEGORIZE_USAGE = "/ledger recat <결제 id> [대분류 번호]"
        private const val SET_CATEGORY_USAGE = "/ledger setcat <결제 id> <번호>"
        private const val ITEMS_USAGE = "/ledger items <결제 id>"
        private const val DELETE_USAGE = "/ledger del <결제 id>"
        private const val DELETE_OK_USAGE = "/ledger delok <결제 id>"
        private const val UNDELETE_USAGE = "/ledger undel <원문 id>"
        private const val CANCEL_USAGE = "/ledger cancel <결제 id>"
        private const val UNCANCEL_USAGE = "/ledger uncancel <결제 id>"
        private const val REASK_USAGE = "/ledger reask <결제 id>"
        private const val QUESTIONS_USAGE = "/ledger q [ASKED|ANSWERED|SKIPPED|WAITING|CANCELED]"
        private const val RAW_USAGE = "/ledger raw [FAILED|IGNORED|PARSED|PENDING|DISMISSED]"
        private const val TPL_OK_USAGE = "/ledger tplok <초안 id>"
        private const val TPL_NO_USAGE = "/ledger tplno <초안 id>"
        private const val AGENT_OK_USAGE = "/ledger agentok <확인 id>"
        private const val CATEGORY_EDIT_USAGE = "/ledger cat add <대분류> [소분류]\n/ledger cat del <대분류> [소분류]"
        private const val TAG_PAYMENT_USAGE = "/ledger tag add <결제 id> <태그>\n/ledger tag rm <결제 id> <태그>"
        private const val TAG_PERIOD_USAGE = "/ledger tag <태그> <기간> (예: 12/5~12/7, 2026-12-05, 오늘)"
        private const val TPL_USAGE = "/ledger tpl [del <템플릿 id>]"
        private const val FILTER_USAGE = "/ledger filter [SENDER|SENDER_EXCLUDE [앱,앱...]] (앱을 비우면 그 필터를 지운다)"
        private const val WD_USAGE = "/ledger wd [add <받는쪽> <분류> [-name 이름] | rm <받는쪽>] (예: /lg wd add 홍길동 주거/통신 > 월세 -name 월세)"
        private const val RAW_ADD_USAGE = "/ledger rawadd [-at \"12-03 06:00\"] [-app 앱] <알림 내용> (예: /lg rawadd -at \"12-03 06:00\" -app SOL 출금 50,000원 입출금(1234))"
        private const val EDIT_USAGE = "/ledger edit <결제 id> 가게|수단 <값> (예: /lg edit 11 가게 풍덕천주유소, /lg edit 11 수단 현금)"

        /** 글로 준 달. 1~12 는 지난 열두 달 가운데 그 달이다. 달이 아니면 null */
        fun parseMonth(arg: String?, current: YearMonth): YearMonth? = when (arg?.lowercase()) {
            null, "this", "이번달" -> current
            "last", "prev", "지난달" -> current.minusMonths(1)
            else -> runCatching { YearMonth.parse(arg) }.getOrNull() ?: arg.toIntOrNull()?.let { latest(it, current) }
        }

        private fun latest(month: Int, current: YearMonth): YearMonth? {
            if (month !in 1..12) return null
            val thisYear = current.withMonth(month)
            return if (thisYear.isAfter(current)) thisYear.minusYears(1) else thisYear
        }
    }
}
