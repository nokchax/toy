package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.ledger.question.LedgerQuestionAnswerService
import com.nokchax.toy.common.ledger.question.LedgerQuestionQueryService
import com.nokchax.toy.common.ledger.question.LedgerQuestionService
import com.nokchax.toy.common.ledger.question.QuestionView
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class LedgerQuestionTools(
    private val questionService: LedgerQuestionService,
    private val answerService: LedgerQuestionAnswerService,
    private val questionQueryService: LedgerQuestionQueryService,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @McpTool(
        name = "ledger_questions",
        description = "봇이 결제마다 보낸 '무엇을 샀는지' 질문과 받은 답. 최근 100개 (가맹점, 금액, 결제 시각, 상태, 답 원문)",
    )
    fun questions(
        @McpToolParam(description = "WAITING(보내기 전) / ASKED(답 기다림) / ANSWERED / SKIPPED / CANCELED. 없으면 전체", required = false) status: LedgerQuestionStatus?,
    ): List<QuestionView> = questionQueryService.questions(chatId, status)

    @McpTool(
        name = "ledger_answer_question",
        description = "봇이 보낸 '무엇을 샀는지' 질문에 답을 단다 (답을 기다리는 질문만: ledger_questions 의 ASKED · WAITING). " +
            "답은 사람이 쓴 말 그대로 넘긴다. 봇이 10초 안에 품목 · 분류로 정리해 질문 메시지를 바꾼다",
    )
    fun answerQuestion(
        @McpToolParam(description = "질문 id (ledger_questions 의 id)") questionId: Long,
        @McpToolParam(description = "사람이 한 답 (예: \"아아랑 샌드위치\")") answer: String,
    ): QuestionView = answerService.answerQuestion(chatId, questionId, answer, clock.now())

    @McpTool(
        name = "ledger_reask",
        description = "결제에 대해 봇이 텔레그램으로 '무엇을 샀는지' 다시 묻게 한다 (답했거나 건너뛴 질문도, 질문이 없던 결제도). 새 답이 오면 품목을 다시 만든다. 사람이 부탁했을 때만 부른다",
    )
    fun reask(
        @McpToolParam(description = "결제 id (ledger_transactions 의 id)") transactionId: Long,
    ): QuestionView = questionService.reask(chatId, transactionId, clock.now())

    @McpTool(name = "ledger_skip_question", description = "답을 기다리는 질문을 건너뛴다 (품목 없이 둔다). ledger_reask 로 다시 물을 수 있다")
    fun skipQuestion(
        @McpToolParam(description = "질문 id (ledger_questions 의 id)") questionId: Long,
    ): QuestionView = answerService.skip(chatId, questionId)

    @McpTool(name = "ledger_never_ask", description = "그 질문의 가게는 앞으로 묻지 않는다 (지금 질문도 건너뜀). 교통 · 구독처럼 늘 같은 결제에 쓴다. 사람이 부탁했을 때만 부른다")
    fun neverAsk(
        @McpToolParam(description = "질문 id (ledger_questions 의 id)") questionId: Long,
    ): QuestionView = answerService.neverAsk(chatId, questionId)
}
