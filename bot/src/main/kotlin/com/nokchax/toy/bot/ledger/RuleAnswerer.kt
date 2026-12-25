package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.function.daysAgo
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.ledger.query.LedgerQueryService
import com.nokchax.toy.common.ledger.query.TransactionView
import com.nokchax.toy.common.ledger.question.LedgerQuestionAnswerService
import com.nokchax.toy.common.ledger.question.LedgerQuestionQueryService
import org.springframework.stereotype.Component
import java.time.Clock

/** Claude 없이 규칙으로 처리한다: 지워 달라는 글 → 답한 질문에 답장한 글(고치기) → 질문의 답 → 직접 기록 */
@Component
class RuleAnswerer(
    private val actions: LedgerAnswerActions,
    private val answerService: LedgerQuestionAnswerService,
    private val questionQueryService: LedgerQuestionQueryService,
    private val queryService: LedgerQueryService,
    private val clock: Clock,
) {
    fun answer(chatId: Long, replyToMessageId: Int?, text: String): AnswerOutcome {
        if (DELETE_REQUEST.containsMatchIn(text)) return delete(chatId, replyToMessageId, text)

        val alreadyAnswered = replyToMessageId?.let { questionQueryService.answeredByMessage(chatId, it) }
        if (alreadyAnswered != null) return actions.revise(chatId, alreadyAnswered.transactionId, text)

        val question = answerService.answer(chatId, replyToMessageId, text, clock.now())
        if (question != null) return actions.answered(question)

        return actions.recordManual(chatId, text) { notRecorded(replyToMessageId) }
    }

    private fun notRecorded(replyToMessageId: Int?) = AnswerOutcome(if (replyToMessageId == null) NO_QUESTION else REPLIED_TO_OTHER)

    private fun delete(chatId: Long, replyToMessageId: Int?, text: String): AnswerOutcome {
        val question = replyToMessageId?.let { questionQueryService.byMessage(chatId, it) } ?: return pickToDelete(chatId, text)
        return actions.confirmDelete(question.chatId, question.transactionId)
    }

    private fun pickToDelete(chatId: Long, text: String): AnswerOutcome {
        val recent = queryService.transactions(chatId, clock.daysAgo(RECENT_DAYS))
        if (recent.isEmpty()) return AnswerOutcome("최근 ${RECENT_DAYS}일 안에 지울 결제가 없다옹")
        val words = deleteWords(text)
        val matched = recent.filter { payment -> words.any { payment.isCalled(it) } }
        return actions.pickToDelete(words, matched.ifEmpty { recent }, matched.isNotEmpty())
    }

    private fun TransactionView.isCalled(word: String): Boolean {
        val merchant = merchant.orEmpty()
        return merchant.contains(word, ignoreCase = true) || (merchant.length >= MIN_WORD_LENGTH && word.contains(merchant, ignoreCase = true))
    }

    companion object {
        private const val RECENT_DAYS = 30L
        private const val MIN_WORD_LENGTH = 2
        private val DELETE_REQUEST = Regex("""삭제|지워|지우기|필요\s*없""")
        private val WORD = Regex("""[가-힣A-Za-z0-9]+""")
        private val PARTICLE = Regex("""(은|는|을|를|도|만|의|에서|에|으로|로)$""")
        private val NOT_MERCHANT = setOf("결제", "내역", "결제내역", "취소", "아예", "그거", "이거", "저거", "해줘", "싶어", "보이고", "있는데", "있어", "정말", "그냥", "하고", "이건", "이거는")
        private const val NO_QUESTION = "답을 기다리는 결제가 없다옹.\n" +
            "직접 적으려면 \"점심 김치찌개 9000원\" 처럼 보내고, 이미 기록한 결제를 고치려면 그 결제 메시지에 답장해줘라옹 (예: 마른오징어는 간식이야).\n" +
            "명령어는 /help 를 봐줘라옹"
        private const val REPLIED_TO_OTHER = "답장한 메시지는 질문이 아니라서 답으로 기록하지 않았다옹.\n" +
            "질문 메시지에 답장하거나, 답장 없이 보내면 가장 최근 질문의 답으로 기록한다옹.\n" +
            "명령어는 /help 를 봐줘라옹"

        /** 지워 달라는 글에서 가게 이름일 수 있는 말 */
        internal fun deleteWords(text: String): List<String> = WORD.findAll(text)
            .map { PARTICLE.replace(it.value, "") }
            .filter { it.length >= MIN_WORD_LENGTH && it !in NOT_MERCHANT && !DELETE_REQUEST.containsMatchIn(it) }
            .distinct()
            .toList()
    }
}
