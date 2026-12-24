package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandHandler
import com.nokchax.toy.bot.command.SubCommand
import com.nokchax.toy.bot.command.SubCommandsOf
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.bot.command.enumArg
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.ledger.question.LedgerQuestionAnswerService
import com.nokchax.toy.common.ledger.question.LedgerQuestionQueryService
import com.nokchax.toy.common.ledger.question.LedgerQuestionService
import com.nokchax.toy.common.ledger.question.QuestionView
import org.springframework.stereotype.Component
import java.time.Clock

@Component
@SubCommandsOf("ledger")
class LedgerQuestionHandler(
    private val questionService: LedgerQuestionService,
    private val answerService: LedgerQuestionAnswerService,
    private val questionQueryService: LedgerQuestionQueryService,
    private val clock: Clock,
) : CommandHandler {

    @SubCommand("pick", usage = PICK_USAGE, description = "최근 답 고르기 (버튼)")
    fun pick(request: BotRequest): TextResponse {
        val number = request.arg(1, PICK_USAGE).toIntOrNull() ?: botError(PICK_USAGE)
        return closed(answerService.pick(request.chatId, request.longArg(0, PICK_USAGE), number, clock.now()))
    }

    @SubCommand("skip", usage = SKIP_USAGE, description = "건너뛰기 (버튼)")
    fun skip(request: BotRequest) = closed(answerService.skip(request.chatId, request.longArg(0, SKIP_USAGE)))

    @SubCommand("never", usage = NEVER_USAGE, description = "이 가게는 안 묻기 (버튼)")
    fun never(request: BotRequest): TextResponse {
        val question = answerService.neverAsk(request.chatId, request.longArg(0, NEVER_USAGE))
        return TextResponse("${LedgerFormats.closed(question)}\n🔕 ${question.merchant} 은(는) 앞으로 묻지 않는다옹")
    }

    @SubCommand("reask", usage = REASK_USAGE, description = "그 결제를 다시 묻기 (답했거나 건너뛴 것도)")
    fun reask(request: BotRequest): String {
        val question = questionService.reask(request.chatId, request.longArg(0, REASK_USAGE), clock.now())
        return "❓ ${LedgerFormats.payment(question)} 다시 묻는다옹 (질문 #${question.id})"
    }

    @SubCommand("q", aliases = ["questions"], usage = QUESTIONS_USAGE, description = "질문과 답 최근 20건")
    fun questions(request: BotRequest): TextResponse {
        val status = request.enumArg<LedgerQuestionStatus>(0, QUESTIONS_USAGE)
        return TextResponse(LedgerListFormats.questionList(questionQueryService.questions(request.chatId, status), status, LIST_LIMIT))
    }

    private fun closed(question: QuestionView) = TextResponse(LedgerFormats.closed(question), LedgerFormats.closedButtons(question))

    companion object {
        private const val LIST_LIMIT = 20
        private const val PICK_USAGE = "/ledger pick <질문 id> <번호>"
        private const val SKIP_USAGE = "/ledger skip <질문 id>"
        private const val NEVER_USAGE = "/ledger never <질문 id>"
        private const val REASK_USAGE = "/ledger reask <결제 id>"
        private const val QUESTIONS_USAGE = "/ledger q [ASKED|ANSWERED|SKIPPED|WAITING|CANCELED]"
    }
}
