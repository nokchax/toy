package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.common.ledger.question.QuestionView

/** 일반 글 · 사진에 하는 답. [answered] 는 이번에 답이 달린 질문이고, 그 질문 메시지는 [answeredText] 로 바꾼다 */
data class AnswerOutcome(
    val reply: String,
    val answered: QuestionView? = null,
    val buttons: List<List<Button>> = emptyList(),
    val answeredText: String? = null,
    val answeredButtons: List<List<Button>> = emptyList(),
)
