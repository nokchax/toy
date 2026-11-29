package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.ledger.NewItem
import com.nokchax.toy.common.ledger.PaymentInfo
import java.math.BigDecimal

/**
 * 답 · 수동 입력을 품목으로 바꾼다 (LLM). 구현은 ClaudeAnswerInterpreter, 테스트에서는 가짜로 바꾼다.
 */
interface AnswerInterpreter {
    /** API 키가 없으면 false. 답은 원문으로만 남고 해석은 키를 넣은 뒤에 한다 */
    val enabled: Boolean

    /** 결제에 대해 받은 답 → 품목. 분류는 categories 안에서 고른다 */
    fun interpret(payment: PaymentInfo, answer: String, categories: List<Category>): List<NewItem>

    /** 질문 없이 보낸 글 → 지출이면 가맹점 · 금액 · 품목, 지출이 아니면 null */
    fun interpretManual(text: String, categories: List<Category>): ManualExpense?
}

data class ManualExpense(
    val merchant: String,
    val amount: BigDecimal,
    val items: List<NewItem>,
)

/** 다시 시도해도 소용없는 실패 (잘못된 요청, 키 오류, 거절 등) */
class InterpretException(
    message: String,
    val retryable: Boolean,
    cause: Throwable? = null,
) : RuntimeException(message, cause)
