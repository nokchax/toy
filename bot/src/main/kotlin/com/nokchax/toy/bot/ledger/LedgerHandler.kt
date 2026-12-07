package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.calendar.CalendarArgs
import com.nokchax.toy.bot.command.BotCommand
import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandHandler
import com.nokchax.toy.bot.command.SubCommand
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterType
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.item.LedgerItemService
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
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * 가계부 질문 버튼과 명령. 버튼은 질문 메시지를 결과로 바꾼다 (TelegramBot 이 콜백이면 원래 메시지를 수정한다).
 * 글로 한 답은 명령이 아니라서 LedgerAnswerHandler 가 받는다.
 */
@Component
@BotCommand("ledger", aliases = ["lg"], description = "가계부")
class LedgerHandler(
    private val questionService: LedgerQuestionService,
    private val queryService: LedgerQueryService,
    private val categoryService: LedgerCategoryService,
    private val itemService: LedgerItemService,
    private val summaryService: LedgerSummaryService,
    private val ingestService: LedgerIngestService,
    private val answerHandler: LedgerAnswerHandler,
    private val tagService: LedgerTagService,
    private val withdrawalService: LedgerWithdrawalService,
    private val templateService: LedgerTemplateService,
    private val filterService: LedgerFilterService,
    private val clock: Clock,
) : CommandHandler {

    @SubCommand("", usage = "/ledger", description = "오늘 · 이번 달 합계와 답을 기다리는 결제")
    fun open(request: BotRequest): TextResponse {
        val headline = LedgerSummaryFormats.headline(summaryService.overview(request.chatId, ZonedDateTime.now(clock)))
        return TextResponse("$headline\n\n${LedgerFormats.openList(questionService.openQuestions(request.chatId))}")
    }

    @SubCommand("sum", aliases = ["s", "summary"], usage = "/ledger sum", description = "오늘 · 이번 주 · 이번 달, 지난달 대비, 분류별 비중")
    fun summary(request: BotRequest) = TextResponse(LedgerSummaryFormats.overview(summaryService.overview(request.chatId, ZonedDateTime.now(clock))))

    @SubCommand("month", aliases = ["m"], usage = "/ledger month [last|2026-11|11]", description = "한 달 결산 (없으면 이번 달)")
    fun month(request: BotRequest): TextResponse {
        val month = parseMonth(request.arg(0), YearMonth.now(clock)) ?: botError("/ledger month [last|2026-11|11]")
        return TextResponse(LedgerSummaryFormats.monthReport(summaryService.monthReport(request.chatId, month)))
    }

    @SubCommand("list", aliases = ["ls", "l"], usage = "/ledger list [일수]", description = "이번 달 결제 (일수를 주면 최근 며칠)")
    fun list(request: BotRequest): TextResponse {
        val now = ZonedDateTime.now(clock)
        val days = request.arg(0)?.toLongOrNull()
        val since = days?.let { now.minusDays(it).truncatedTo(ChronoUnit.DAYS) } ?: now.withDayOfMonth(1).truncatedTo(ChronoUnit.DAYS)
        val title = days?.let { "최근 ${it}일" } ?: "${now.monthValue}월"
        return TextResponse(LedgerFormats.transactions(title, queryService.transactions(request.chatId, since)))
    }

    @SubCommand(
        "cat",
        aliases = ["category"],
        usage = "/ledger cat [add|del <대분류> [소분류]]",
        description = "분류 보기 · 추가 · 삭제",
    )
    fun category(request: BotRequest): TextResponse {
        val usage = "/ledger cat add <대분류> [소분류]\n/ledger cat del <대분류> [소분류]"
        val chatId = request.chatId
        return when (request.arg(0)?.lowercase()) {
            null, "list", "ls" -> TextResponse(LedgerFormats.categories(categoryService.list(chatId)))

            "add", "a" -> {
                val added = categoryService.add(chatId, request.arg(1, usage), request.arg(2))
                TextResponse("🏷 ${added.label} 추가했다옹\n\n${LedgerFormats.categories(categoryService.list(chatId))}")
            }

            "del", "delete", "rm" -> {
                val removed = Category(request.arg(1, usage), request.arg(2))
                val movedTo = categoryService.remove(chatId, removed.major, removed.minor)
                TextResponse("🏷 ${removed.label} 지웠다옹. 그 분류 품목은 ${movedTo.label} 로 옮겼다옹\n\n${LedgerFormats.categories(categoryService.list(chatId))}")
            }

            else -> botError(usage)
        }
    }

    @SubCommand("pick", usage = "/ledger pick <질문 id> <번호>", description = "최근 답 고르기 (버튼)")
    fun pick(request: BotRequest): TextResponse {
        val usage = "/ledger pick <질문 id> <번호>"
        val index = request.arg(1, usage).toIntOrNull() ?: botError(usage)
        return closed(questionService.pick(request.chatId, request.longArg(0, usage), index, ZonedDateTime.now(clock)))
    }

    @SubCommand("skip", usage = "/ledger skip <질문 id>", description = "건너뛰기 (버튼)")
    fun skip(request: BotRequest) = closed(questionService.skip(request.chatId, request.longArg(0, "/ledger skip <질문 id>")))

    @SubCommand("never", usage = "/ledger never <질문 id>", description = "이 가게는 안 묻기 (버튼)")
    fun never(request: BotRequest): TextResponse {
        val question = questionService.neverAsk(request.chatId, request.longArg(0, "/ledger never <질문 id>"))
        return TextResponse("${LedgerFormats.closed(question)}\n🔕 ${question.merchant} 은(는) 앞으로 묻지 않는다옹")
    }

    /** 대분류를 고르고, 소분류가 있으면 대분류 번호를 붙여 다시 불러 소분류를 고른다 */
    @SubCommand("recat", usage = "/ledger recat <결제 id> [대분류 번호]", description = "분류 바꾸기 (버튼)")
    fun recategorize(request: BotRequest): TextResponse {
        val payment = itemService.paymentItems(request.chatId, request.longArg(0, "/ledger recat <결제 id> [대분류 번호]"))
        val choices = categoryService.choices(request.chatId)
        val majorNo = request.arg(1)?.let { it.toIntOrNull() ?: botError("/ledger recat <결제 id> [대분류 번호]") }
            ?: return TextResponse(LedgerFormats.categoryPicker(payment), LedgerFormats.majorButtons(payment.transactionId, choices, payment.category))
        val major = LedgerFormats.majors(choices).getOrNull(majorNo - 1) ?: botError("분류 목록이 바뀌었다옹. 다시 골라줘라옹")
        return TextResponse("${LedgerFormats.categoryPicker(payment)}\n\n$major 의 어느 분류일까옹?", LedgerFormats.minorButtons(payment.transactionId, major, choices, payment.category))
    }

    @SubCommand("setcat", usage = "/ledger setcat <결제 id> <번호>", description = "분류 고르기 (버튼)")
    fun setCategory(request: BotRequest): TextResponse {
        val usage = "/ledger setcat <결제 id> <번호>"
        val transactionId = request.longArg(0, usage)
        val index = request.arg(1, usage).toIntOrNull() ?: botError(usage)
        val category = categoryService.choices(request.chatId).getOrNull(index - 1) ?: botError("분류 목록이 바뀌었다옹. 다시 골라줘라옹")
        val payment = itemService.recategorize(request.chatId, transactionId, category)
        return TextResponse("${LedgerFormats.paymentItems(payment)}\n🏷 분류를 바꿨다옹", LedgerFormats.itemButtons(transactionId))
    }

    @SubCommand("edit", aliases = ["e"], usage = EDIT_USAGE, description = "결제의 가게 · 결제수단 고치기 (결제수단 - 는 지우기)")
    fun edit(request: BotRequest): TextResponse {
        val transactionId = request.longArg(0, EDIT_USAGE)
        val value = request.rest(2, EDIT_USAGE)
        val (payment, done) = when (request.arg(1, EDIT_USAGE).lowercase()) {
            "가게", "사용처", "shop", "merchant" -> itemService.editPayment(request.chatId, transactionId, value, null).let { it to "가게를 고쳤다옹: ${it.payment.merchant}" }

            "수단", "결제수단", "pay", "method" -> itemService.editPayment(request.chatId, transactionId, null, value.takeIf { it != "-" } ?: "")
                .let { it to (it.payment.paymentMethod?.let { method -> "결제수단을 고쳤다옹: $method" } ?: "결제수단을 지웠다옹") }

            else -> botError(EDIT_USAGE)
        }
        return TextResponse("${LedgerFormats.paymentItems(payment)}\n✏️ $done", LedgerFormats.itemButtons(transactionId))
    }

    @SubCommand("items", usage = "/ledger items <결제 id>", description = "결제 품목 보기")
    fun items(request: BotRequest): TextResponse {
        val payment = itemService.paymentItems(request.chatId, request.longArg(0, "/ledger items <결제 id>"))
        return TextResponse(LedgerFormats.paymentItems(payment), LedgerFormats.itemButtons(payment.transactionId))
    }

    @SubCommand("del", aliases = ["delete", "rm"], usage = "/ledger del <결제 id>", description = "결제 아예 지우기 (결제가 아닌 알림 등). 한 번 더 묻는다")
    fun delete(request: BotRequest): TextResponse {
        val payment = itemService.paymentItems(request.chatId, request.longArg(0, "/ledger del <결제 id>"))
        return TextResponse(LedgerFormats.deleteConfirm(payment), LedgerFormats.deleteConfirmButtons(payment.transactionId))
    }

    @SubCommand("delok", usage = "/ledger delok <결제 id>", description = "결제 지우기 확인 (버튼)")
    fun deleteConfirmed(request: BotRequest): TextResponse {
        val deleted = itemService.delete(request.chatId, request.longArg(0, "/ledger delok <결제 id>"))
        return TextResponse(LedgerFormats.deleted(deleted), LedgerFormats.deletedButtons(deleted))
    }

    @SubCommand("undel", usage = "/ledger undel <원문 id>", description = "지운 결제 되돌리기 (버튼). 알림 원문을 다시 처리해 결제를 새로 만든다")
    fun undelete(request: BotRequest): TextResponse {
        val transactionId = ingestService.restoreDismissed(request.chatId, request.longArg(0, "/ledger undel <원문 id>"))
            ?: botError("원문을 다시 처리했지만 결제가 되지 않았다옹 (지금 파서로는 결제가 아님)")
        val payment = itemService.paymentItems(request.chatId, transactionId)
        return TextResponse("${LedgerFormats.paymentItems(payment)}\n↩️ 되돌렸다옹 (다시 묻는다옹)", LedgerFormats.itemButtons(payment.transactionId))
    }

    @SubCommand("add", aliases = ["a"], usage = "/ledger add <글>", description = "카드 알림 없는 지출 직접 기록 (예: /lg add 점심 김치찌개 9000원)")
    fun addManual(request: BotRequest): TextResponse {
        val outcome = answerHandler.addManual(request.chatId, request.rest(0, "/ledger add <글> (예: /lg add 점심 김치찌개 9000원)"))
        return TextResponse(outcome.reply, outcome.buttons)
    }

    @SubCommand("cancel", usage = "/ledger cancel <결제 id>", description = "취소로 표시 (합계에서 빠짐. 카드 취소 문자가 안 왔을 때)")
    fun cancel(request: BotRequest): TextResponse {
        val transactionId = request.longArg(0, "/ledger cancel <결제 id>")
        val payment = itemService.cancel(request.chatId, transactionId, ZonedDateTime.now(clock))
        return TextResponse("${LedgerFormats.paymentItems(payment)}\n🚫 취소로 표시했다옹", LedgerFormats.canceledButtons(transactionId))
    }

    @SubCommand("uncancel", usage = "/ledger uncancel <결제 id>", description = "취소 표시 되돌리기")
    fun uncancel(request: BotRequest): TextResponse {
        val transactionId = request.longArg(0, "/ledger uncancel <결제 id>")
        val payment = itemService.restore(request.chatId, transactionId)
        return TextResponse("${LedgerFormats.paymentItems(payment)}\n↩️ 취소를 되돌렸다옹 (다시 물으려면 /lg reask $transactionId)", LedgerFormats.itemButtons(transactionId))
    }

    @SubCommand("reask", usage = "/ledger reask <결제 id>", description = "그 결제를 다시 묻기 (답했거나 건너뛴 것도)")
    fun reask(request: BotRequest): String {
        val question = questionService.reask(request.chatId, request.longArg(0, "/ledger reask <결제 id>"), ZonedDateTime.now(clock))
        return "❓ ${LedgerFormats.payment(question)} 다시 묻는다옹 (질문 #${question.id})"
    }

    @SubCommand("q", aliases = ["questions"], usage = "/ledger q [ASKED|ANSWERED|SKIPPED|WAITING|CANCELED]", description = "질문과 답 최근 20건")
    fun questions(request: BotRequest): TextResponse {
        val status = request.arg(0)?.let { enumArg<LedgerQuestionStatus>(it, "/ledger q [ASKED|ANSWERED|SKIPPED|WAITING|CANCELED]") }
        return TextResponse(LedgerFormats.questionList(questionService.questions(request.chatId, status), status, LIST_LIMIT))
    }

    @SubCommand("raw", usage = "/ledger raw [FAILED|IGNORED|PARSED|PENDING|DISMISSED]", description = "폰에서 받은 알림 원문 최근 10건 (파서가 못 읽은 것은 FAILED)")
    fun raw(request: BotRequest): TextResponse {
        val status = request.arg(0)?.let { enumArg<LedgerParseStatus>(it, "/ledger raw [FAILED|IGNORED|PARSED|PENDING|DISMISSED]") }
        return TextResponse(LedgerFormats.rawMessages(queryService.rawMessages(request.chatId, status), status, RAW_LIMIT))
    }

    /** 은행 출금 알림을 결제로 넣을 상대: 목록 · 추가 · 빼기. 이미 받은 출금은 MCP reprocess_ledger 로 다시 처리하면 결제가 된다 */
    @SubCommand("wd", aliases = ["withdraw"], usage = WD_USAGE, description = "출금 알림을 결제로 넣을 상대 (전세대출 이자 · 월세 등)")
    fun withdrawals(request: BotRequest): TextResponse {
        val text = when (request.arg(0)?.lowercase()) {
            null -> {
                val list = withdrawalService.list(request.chatId)
                if (list.isEmpty()) {
                    "🏦 출금을 결제로 넣는 상대가 없다옹\n$WD_USAGE"
                } else {
                    "🏦 출금을 결제로 넣는 상대\n" + list.joinToString("\n") { "· ${it.counterparty} → ${it.name} (${it.category ?: "분류 없음"})" }
                }
            }

            "add" -> {
                val target = withdrawalService.add(request.chatId, request.arg(1, WD_USAGE), request.option("name"), request.rest(2, WD_USAGE))
                "🏦 다음 출금부터 ${target.counterparty} 로 나가는 돈을 ${target.name} (${target.category}) 로 넣는다옹"
            }

            "rm", "del" -> {
                val target = withdrawalService.remove(request.chatId, request.arg(1, WD_USAGE))
                "🏦 ${target.counterparty} 출금은 이제 결제로 넣지 않는다옹 (넣은 결제는 그대로)"
            }

            else -> botError(WD_USAGE)
        }
        return TextResponse(text)
    }

    /** 폰이 보내지 못한 알림을 옮겨 넣기. 텔레그램 명령은 줄바꿈이 공백이 된다 (파서는 상관없다) */
    @SubCommand("rawadd", usage = RAW_ADD_USAGE, description = "폰이 못 보낸 알림 원문 넣기 (결제면 결제가 되고, 아니면 원문만 남는다)")
    fun rawAdd(request: BotRequest): TextResponse {
        val raw = ingestService.addRawMessage(request.chatId, request.option("app"), request.rest(0, RAW_ADD_USAGE), request.option("at"))
        return TextResponse("📨 원문을 넣었다옹\n\n${LedgerFormats.rawMessage(raw)}")
    }

    /**
     * 태그. 띄어쓰기 없는 이름만 (예: 공주여행).
     * /lg tag · /lg tag 공주여행 · /lg tag 공주여행 12/5~12/7 · /lg tag add|rm <결제 id> 공주여행 · /lg tag del 공주여행
     */
    @SubCommand("tag", aliases = ["t"], usage = "/ledger tag [이름 [기간]|add|rm|del]", description = "태그 (여행처럼 결제 묶어 보기)")
    fun tag(request: BotRequest): TextResponse {
        val chatId = request.chatId
        val pairUsage = "/ledger tag add <결제 id> <태그>\n/ledger tag rm <결제 id> <태그>"
        return when (request.arg(0)?.lowercase()) {
            null, "list", "ls" -> TextResponse(LedgerTagFormats.list(tagService.list(chatId)))

            "add", "a" -> {
                val tag = tagService.attach(chatId, request.longArg(1, pairUsage), request.arg(2, pairUsage))
                TextResponse(LedgerTagFormats.changed(tag, if (tag.added > 0) "붙였다옹" else "이미 붙어 있다옹"))
            }

            "rm", "remove" -> TextResponse(LedgerTagFormats.changed(tagService.detach(chatId, request.longArg(1, pairUsage), request.arg(2, pairUsage)), "뗐다옹"))

            "del", "delete" -> {
                val name = request.arg(1, "/ledger tag del <태그>")
                val detached = tagService.delete(chatId, name)
                TextResponse("🔖 $name 태그를 지웠다옹 (결제 ${detached}건은 그대로, 태그만 뗌)")
            }

            else -> {
                val name = request.arg(0, "/ledger tag <태그>")
                if (request.arg(1) == null) return TextResponse(LedgerTagFormats.report(tagService.report(chatId, name)))
                // "12/5 ~ 12/7" 처럼 띄어 써도 된다
                val period = request.rest(1, "/ledger tag <태그> <기간>").replace(" ", "")
                val (from, to) = CalendarArgs.dates(period, LocalDate.now(clock), future = false) ?: botError("/ledger tag <태그> <기간> (예: 12/5~12/7, 2026-12-05, 오늘)")
                val tag = tagService.create(chatId, name, from, to)
                TextResponse(LedgerTagFormats.changed(tag, "기간을 정했다옹. 이미 있던 결제 ${tag.added}건에 붙였고, 새로 들어오는 결제에도 붙인다옹"))
            }
        }
    }

    /** 알림 템플릿 · 필터 · 답을 기다리는 새 형식 초안. 템플릿 추가는 새 형식 알림이 오면 묻고, 직접 넣을 때는 MCP ledger_add_template */
    @SubCommand("tpl", aliases = ["template"], usage = TPL_USAGE, description = "알림 템플릿 목록 · 지우기")
    fun templates(request: BotRequest): TextResponse = when (request.arg(0)?.lowercase()) {
        null, "list", "ls" -> TextResponse(LedgerTemplateFormats.list(templateService.templates(), filterService.filters(), templateService.openProposals(request.chatId)))

        "del", "rm" -> {
            val template = templateService.deleteTemplate(request.longArg(1, TPL_USAGE))
            TextResponse("🧩 템플릿 #${template.id} ${template.name} 를 지웠다옹 (만든 결제는 그대로)")
        }

        else -> botError(TPL_USAGE)
    }

    @SubCommand("tplok", usage = "/ledger tplok <초안 id>", description = "새 알림 형식 템플릿 추가 (버튼)")
    fun approveTemplate(request: BotRequest) = TextResponse(LedgerTemplateFormats.approved(templateService.approve(request.chatId, request.longArg(0, "/ledger tplok <초안 id>"))))

    @SubCommand("tplno", usage = "/ledger tplno <초안 id>", description = "새 알림 형식 무시 (버튼)")
    fun rejectTemplate(request: BotRequest) = TextResponse(LedgerTemplateFormats.rejected(templateService.reject(request.chatId, request.longArg(0, "/ledger tplno <초안 id>"))))

    /** 템플릿 앞의 보낸 앱 필터. 값을 주지 않으면 그 필터를 지운다 */
    @SubCommand("filter", usage = FILTER_USAGE, description = "알림 필터 (받는 앱 · 거르는 앱)")
    fun filter(request: BotRequest): TextResponse {
        val typeArg = request.arg(0) ?: return TextResponse(LedgerTemplateFormats.filters(filterService.filters()))
        val type = enumArg<LedgerNotificationFilterType>(typeArg, FILTER_USAGE)
        val values = request.arg(1)?.let { request.rest(1, FILTER_USAGE).split(',', ' ').filter { it.isNotBlank() } } ?: emptyList()
        return TextResponse(LedgerTemplateFormats.filter(type.name, filterService.setFilter(type, values)))
    }

    private inline fun <reified T : Enum<T>> enumArg(text: String, usage: String): T = enumValues<T>().firstOrNull { it.name.equals(text, ignoreCase = true) } ?: botError(usage)

    @SubCommand("agentok", usage = "/ledger agentok <확인 id>", description = "Claude 가 하려는 작업 실행 (버튼)")
    fun agentApprove(request: BotRequest): TextResponse = agentDecision(request, approve = true)

    @SubCommand("agentno", usage = "/ledger agentno <확인 id>", description = "Claude 가 하려는 작업 그만 (버튼)")
    fun agentDeny(request: BotRequest): TextResponse = agentDecision(request, approve = false)

    private fun agentDecision(request: BotRequest, approve: Boolean): TextResponse {
        val outcome = answerHandler.confirmAgent(request.chatId, request.arg(0, "/ledger agentok <확인 id>"), approve)
        return TextResponse(outcome.reply, outcome.buttons)
    }

    private fun closed(question: QuestionView) = TextResponse(LedgerFormats.closed(question), LedgerFormats.closedButtons(question))

    companion object {
        private const val LIST_LIMIT = 20
        private const val RAW_LIMIT = 10
        private const val TPL_USAGE = "/ledger tpl [del <템플릿 id>]"
        private const val FILTER_USAGE = "/ledger filter [SENDER|SENDER_EXCLUDE [앱,앱...]] (앱을 비우면 그 필터를 지운다)"
        private const val WD_USAGE = "/ledger wd [add <받는쪽> <분류> [-name 이름] | rm <받는쪽>] (예: /lg wd add 홍길동 주거/통신 > 월세 -name 월세)"
        private const val RAW_ADD_USAGE = "/ledger rawadd [-at \"12-03 06:00\"] [-app 앱] <알림 내용> (예: /lg rawadd -at \"12-03 06:00\" -app SOL 출금 50,000원 입출금(1234))"
        private const val EDIT_USAGE = "/ledger edit <결제 id> 가게|수단 <값> (예: /lg edit 11 가게 풍덕천주유소, /lg edit 11 수단 현금)"

        /** null → 이번 달, last · 지난달 → 지난달, 2026-11, 11 (이번 달보다 뒤면 작년) */
        fun parseMonth(arg: String?, current: YearMonth): YearMonth? = when (arg?.lowercase()) {
            null, "this", "이번달" -> current

            "last", "prev", "지난달" -> current.minusMonths(1)

            else -> runCatching { YearMonth.parse(arg) }.getOrNull()
                ?: arg.toIntOrNull()?.takeIf { it in 1..12 }?.let { m ->
                    current.withMonth(m).let { if (it.isAfter(current)) it.minusYears(1) else it }
                }
        }
    }
}
