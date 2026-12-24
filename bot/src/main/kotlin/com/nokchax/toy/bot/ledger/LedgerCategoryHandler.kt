package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandHandler
import com.nokchax.toy.bot.command.SubCommand
import com.nokchax.toy.bot.command.SubCommandsOf
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import com.nokchax.toy.common.ledger.item.LedgerItemService
import com.nokchax.toy.common.ledger.item.LedgerPaymentService
import org.springframework.stereotype.Component

@Component
@SubCommandsOf("ledger")
class LedgerCategoryHandler(
    private val categoryService: LedgerCategoryService,
    private val itemService: LedgerItemService,
    private val paymentService: LedgerPaymentService,
) : CommandHandler {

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

    /** 버튼이 보낸 순번(1부터)으로 고른다. 그사이 목록이 바뀌었으면 다시 고르게 한다 */
    private fun <T> List<T>.numbered(number: String, usage: String): T = getOrNull((number.toIntOrNull() ?: botError(usage)) - 1) ?: botError("분류 목록이 바뀌었다옹. 다시 골라줘라옹")

    companion object {
        private const val CATEGORY_EDIT_USAGE = "/ledger cat add <대분류> [소분류]\n/ledger cat del <대분류> [소분류]"
        private const val RECATEGORIZE_USAGE = "/ledger recat <결제 id> [대분류 번호]"
        private const val SET_CATEGORY_USAGE = "/ledger setcat <결제 id> <번호>"
    }
}
