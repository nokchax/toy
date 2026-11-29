package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.BotCommand
import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandHandler
import com.nokchax.toy.bot.command.SubCommand
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.ledger.LedgerCategoryService
import com.nokchax.toy.common.ledger.LedgerItemService
import com.nokchax.toy.common.ledger.LedgerQueryService
import com.nokchax.toy.common.ledger.LedgerQuestionService
import com.nokchax.toy.common.ledger.QuestionView
import org.springframework.stereotype.Component
import java.time.Clock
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
    private val clock: Clock,
) : CommandHandler {

    @SubCommand("", usage = "/ledger", description = "답을 기다리는 결제")
    fun open(request: BotRequest) = TextResponse(LedgerFormats.openList(questionService.openQuestions(request.chatId)))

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

    @SubCommand("recat", usage = "/ledger recat <결제 id>", description = "분류 바꾸기 (버튼)")
    fun recategorize(request: BotRequest): TextResponse {
        val payment = itemService.paymentItems(request.chatId, request.longArg(0, "/ledger recat <결제 id>"))
        val choices = categoryService.choices(request.chatId)
        return TextResponse(LedgerFormats.categoryPicker(payment), LedgerFormats.categoryButtons(payment.transactionId, choices, payment.category))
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

    @SubCommand("items", usage = "/ledger items <결제 id>", description = "결제 품목 보기")
    fun items(request: BotRequest): TextResponse {
        val payment = itemService.paymentItems(request.chatId, request.longArg(0, "/ledger items <결제 id>"))
        return TextResponse(LedgerFormats.paymentItems(payment), LedgerFormats.itemButtons(payment.transactionId))
    }

    private fun closed(question: QuestionView) = TextResponse(LedgerFormats.closed(question))
}
