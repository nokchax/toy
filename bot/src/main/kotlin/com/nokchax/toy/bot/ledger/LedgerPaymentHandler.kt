package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandHandler
import com.nokchax.toy.bot.command.SubCommand
import com.nokchax.toy.bot.command.SubCommandsOf
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.item.LedgerItemService
import com.nokchax.toy.common.ledger.item.LedgerPaymentDeletionService
import com.nokchax.toy.common.ledger.item.LedgerPaymentService
import org.springframework.stereotype.Component
import java.time.Clock

@Component
@SubCommandsOf("ledger")
class LedgerPaymentHandler(
    private val itemService: LedgerItemService,
    private val paymentService: LedgerPaymentService,
    private val deletionService: LedgerPaymentDeletionService,
    private val ingestService: LedgerIngestService,
    private val answerActions: LedgerAnswerActions,
    private val clock: Clock,
) : CommandHandler {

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
        val deleted = deletionService.delete(request.chatId, request.longArg(0, DELETE_OK_USAGE))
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

    companion object {
        private const val EDIT_USAGE = "/ledger edit <결제 id> 가게|수단 <값> (예: /lg edit 11 가게 풍덕천주유소, /lg edit 11 수단 현금)"
        private const val ITEMS_USAGE = "/ledger items <결제 id>"
        private const val DELETE_USAGE = "/ledger del <결제 id>"
        private const val DELETE_OK_USAGE = "/ledger delok <결제 id>"
        private const val UNDELETE_USAGE = "/ledger undel <원문 id>"
        private const val CANCEL_USAGE = "/ledger cancel <결제 id>"
        private const val UNCANCEL_USAGE = "/ledger uncancel <결제 id>"
    }
}
