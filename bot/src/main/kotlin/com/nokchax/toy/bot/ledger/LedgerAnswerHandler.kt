package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.ledger.LedgerQuestionService
import com.nokchax.toy.common.ledger.QuestionView
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.ZonedDateTime

/**
 * 명령어가 아닌 글 = 가계부 질문의 답.
 * 질문 메시지에 답장했으면 그 질문, 아니면 가장 최근에 물어본 미응답 질문에 단다.
 * 지금은 답 원문만 저장한다 (품목으로 바꾸는 건 5단계).
 */
@Component
class LedgerAnswerHandler(
    private val questionService: LedgerQuestionService,
    private val clock: Clock,
) {

    fun handle(chatId: Long, replyToMessageId: Int?, text: String): AnswerOutcome = try {
        val question = questionService.answer(chatId, replyToMessageId, text, ZonedDateTime.now(clock))
        if (question == null) {
            AnswerOutcome("답을 기다리는 결제가 없다옹. 명령어는 /help 를 봐줘라옹")
        } else {
            AnswerOutcome("📝 기록했다옹\n${LedgerFormats.closed(question)}", question)
        }
    } catch (e: BotException) {
        AnswerOutcome(e.message ?: "기록하지 못했다옹")
    }
}

/** reply: 답장으로 보낼 글. answered: 답을 단 질문 (질문 메시지를 결과로 바꾸는 데 쓴다) */
data class AnswerOutcome(
    val reply: String,
    val answered: QuestionView? = null,
)
