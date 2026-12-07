package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.ledger.item.ItemView
import com.nokchax.toy.common.ledger.item.NewItem
import com.nokchax.toy.common.ledger.item.PaymentInfo
import com.nokchax.toy.common.ledger.template.TemplateDraft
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

    /** 결제에 대해 받은 사진 (영수증 · 주문 화면, JPEG) → 품목. caption 은 사진에 붙인 글 */
    fun interpretImage(payment: PaymentInfo, jpeg: ByteArray, caption: String?, categories: List<Category>): List<NewItem>

    /** 이미 있는 품목을 사람의 말("마른오징어는 간식이야", "콜라는 빼줘")대로 고친 전체 목록 */
    fun revise(payment: PaymentInfo, current: List<ItemView>, request: String, categories: List<Category>): List<NewItem>

    /** 질문 없이 보낸 사진 → 영수증 · 주문 화면이면 가맹점 · 금액 · 품목, 아니면 null */
    fun interpretManualImage(jpeg: ByteArray, caption: String?, categories: List<Category>): ManualExpense?

    /** 가게 이름만 보고 categories 중 분류 하나를 추정한다 ("풍덕천주유소" → "교통/차량 > 주유"). 이름으로 알 수 없으면 null */
    fun guessCategory(merchant: String, categories: List<Category>): String?

    /** 맞는 템플릿이 없는 알림 원문 → 템플릿 초안 (형식 · 읽는 규칙). sender: 보낸 앱 (단서) */
    fun draftTemplate(body: String, sender: String?): TemplateDraft
}

data class ManualExpense(
    val merchant: String,
    val amount: BigDecimal,
    val items: List<NewItem>,
)

/**
 * 해석 실패.
 * - retryable: 잠깐 뒤 다시 하면 될 수 있다 (요청 한도, 서버 오류). false 면 그 답은 포기한다 (잘못된 요청, 거절 등)
 * - configError: 답 탓이 아니라 설정 탓 (키 오류 · 권한 · 크레딧 부족). 답을 포기하지 않고 설정을 고칠 때까지 기다린다
 */
class InterpretException(
    message: String,
    val retryable: Boolean,
    cause: Throwable? = null,
    val configError: Boolean = false,
) : RuntimeException(message, cause) {
    /** 이 건을 포기하지 않고 다음 차례에 다시 (잠깐 실패이거나 설정 탓) */
    val retryLater: Boolean get() = retryable || configError
}
