package com.nokchax.toy.common.ledger

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerItem
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerItemSource
import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestion
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.ellipsis
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.ZonedDateTime

/**
 * 품목 저장. 답 · 수동 입력을 품목으로 바꾸는 해석(LLM)은 bot 이 하고, 여기는 결과를 받아 저장만 한다
 * (common 에 LLM 의존성을 두지 않는다 - docs/ledger-plan.md).
 */
@Service
class LedgerItemService(
    private val questionRepository: LedgerQuestionRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val itemRepository: LedgerItemRepository,
    private val categoryService: LedgerCategoryService,
) {

    /** 답을 품목으로 바꿀 차례인 질문 */
    @Transactional(readOnly = true)
    fun pendingInterpretations(): List<InterpretTask> = questionRepository
        .findTop10ByStatusAndInterpretedAtIsNullAndInterpretAttemptsLessThanOrderByAnsweredAt(LedgerQuestionStatus.ANSWERED, LedgerQuestion.MAX_INTERPRET_ATTEMPTS)
        .map { question ->
            val transaction = transactionRepository.findById(question.transactionId).orElseThrow()
            InterpretTask(
                questionId = question.id,
                transactionId = transaction.id,
                chatId = question.chatId,
                telegramMessageId = question.telegramMessageId,
                payment = PaymentInfo(
                    merchant = transaction.merchantId?.let { merchantRepository.findById(it).orElse(null)?.displayName } ?: "(가맹점 모름)",
                    amount = transaction.amount,
                    currency = transaction.currency,
                    paidAt = transaction.paidAt,
                    paymentMethod = transaction.paymentMethod,
                ),
                answer = question.answerText ?: "",
            )
        }

    /** 해석 결과 저장: 그 결제의 품목을 바꾸고 대표 분류를 정한다 */
    @Transactional
    fun saveInterpretation(questionId: Long, items: List<NewItem>, now: ZonedDateTime): List<ItemView> {
        val question = questionRepository.findById(questionId).orElseThrow()
        val transaction = transactionRepository.findById(question.transactionId).orElseThrow()
        val saved = replaceItems(transaction, items, LedgerItemSource.ANSWER)
        question.markInterpreted(now)
        return saved
    }

    /** 해석 실패. giveUp 이면 더 시도하지 않는다 (답 원문은 남는다) */
    @Transactional
    fun interpretFailed(questionId: Long, error: String, giveUp: Boolean) {
        questionRepository.findById(questionId).orElseThrow().interpretFailed(error, giveUp)
    }

    /** 질문 없이 보낸 수동 입력 ("점심 김치찌개 9000원") → 결제 + 품목 */
    @Transactional
    fun createManual(chatId: Long, merchantName: String, amount: BigDecimal, items: List<NewItem>, now: ZonedDateTime): ManualResult {
        val name = merchantName.trim().ifEmpty { "수동 입력" }.ellipsis(LedgerMerchant.RAW_NAME_LENGTH)
        val merchant = merchantRepository.findByChatIdAndRawName(chatId, name)
            ?: merchantRepository.save(LedgerMerchant(chatId, name, name.ellipsis(LedgerMerchant.DISPLAY_NAME_LENGTH)))
        val transaction = transactionRepository.save(
            LedgerTransaction(
                chatId = chatId,
                rawMessageId = null,
                merchantId = merchant.id,
                source = LedgerTransactionSource.MANUAL,
                paidAt = now,
                amount = amount,
                currency = "KRW",
                paymentMethod = null,
                installmentMonths = 0,
            ),
        )
        return ManualResult(transaction.id, merchant.displayName, amount, replaceItems(transaction, items, LedgerItemSource.MANUAL))
    }

    /** 결제와 그 품목 (분류 바꾸기 화면) */
    @Transactional(readOnly = true)
    fun paymentItems(chatId: Long, transactionId: Long): PaymentItems = view(transaction(chatId, transactionId))

    /** 자연어로 고친 품목으로 바꾼다 (bot 이 Claude 로 고친 목록을 만든다) */
    @Transactional
    fun revise(chatId: Long, transactionId: Long, items: List<NewItem>): PaymentItems {
        val transaction = transaction(chatId, transactionId)
        replaceItems(transaction, items, LedgerItemSource.ANSWER)
        return view(transaction)
    }

    /** 결제의 분류를 사람이 고른 것으로 바꾼다. 품목이 여러 개면 모두 같은 분류로 */
    @Transactional
    fun recategorize(chatId: Long, transactionId: Long, category: Category): PaymentItems {
        val transaction = transaction(chatId, transactionId)
        val resolved = categoryService.resolve(chatId, category.label)
        itemRepository.findAllByTransactionIdInOrderById(listOf(transaction.id)).forEach { it.categorize(resolved) }
        transaction.categorize(resolved)
        return view(transaction)
    }

    private fun transaction(chatId: Long, transactionId: Long): LedgerTransaction = transactionRepository.findById(transactionId)
        .filter { it.chatId == chatId }
        .orElse(null) ?: botError("없는 결제다옹: #$transactionId")

    private fun view(transaction: LedgerTransaction) = PaymentItems(
        transactionId = transaction.id,
        payment = PaymentInfo(
            merchant = transaction.merchantId?.let { merchantRepository.findById(it).orElse(null)?.displayName } ?: "(가맹점 모름)",
            amount = transaction.amount,
            currency = transaction.currency,
            paidAt = transaction.paidAt,
            paymentMethod = transaction.paymentMethod,
        ),
        answer = questionRepository.findByTransactionId(transaction.id)?.answerText ?: "",
        category = transaction.category,
        items = itemRepository.findAllByTransactionIdInOrderById(listOf(transaction.id)).map { ItemView.of(it) },
    )

    private fun replaceItems(transaction: LedgerTransaction, items: List<NewItem>, source: LedgerItemSource): List<ItemView> {
        itemRepository.deleteAllByTransactionId(transaction.id)
        val saved = itemRepository.saveAll(
            items.map {
                // LLM 이 목록에 없는 이름을 내면 가장 가까운 분류로 맞춘다 (소분류 → 대분류 → 기타)
                val category = categoryService.resolve(transaction.chatId, it.category.label)
                LedgerItem(
                    transactionId = transaction.id,
                    name = it.name.trim().ifEmpty { "(이름 없음)" }.ellipsis(LedgerItem.NAME_LENGTH),
                    quantity = it.quantity.coerceAtLeast(1),
                    amount = it.amount?.takeIf { amount -> amount.signum() > 0 },
                    categoryMajor = category.major,
                    categoryMinor = category.minor,
                    memo = it.memo?.trim()?.ifEmpty { null }?.ellipsis(LedgerItem.MEMO_LENGTH),
                    source = source,
                )
            },
        )
        // 대표 분류: 금액이 가장 큰 품목. 금액을 모르면 첫 품목
        transaction.categorize((saved.maxByOrNull { it.amount ?: BigDecimal.ZERO } ?: saved.firstOrNull())?.category)
        return saved.map { ItemView.of(it) }
    }
}

/** 해석할 답 하나 */
data class InterpretTask(
    val questionId: Long,
    val transactionId: Long,
    val chatId: Long,
    val telegramMessageId: Int?,
    val payment: PaymentInfo,
    val answer: String,
)

data class PaymentInfo(
    val merchant: String,
    val amount: BigDecimal,
    val currency: String,
    val paidAt: ZonedDateTime,
    val paymentMethod: String?,
)

/** 해석 결과 품목 (저장 전) */
data class NewItem(
    val name: String,
    val quantity: Int,
    val amount: BigDecimal?,
    val category: Category,
    val memo: String?,
)

data class ItemView(
    val name: String,
    val quantity: Int,
    val amount: BigDecimal?,
    val category: Category,
    val memo: String?,
) {
    companion object {
        fun of(item: LedgerItem) = ItemView(item.name, item.quantity, item.amount, item.category, item.memo)
    }
}

/** 결제 하나와 그 품목 */
data class PaymentItems(
    val transactionId: Long,
    val payment: PaymentInfo,
    /** 질문에 한 답 원문. 수동 입력이면 빈 문자열 */
    val answer: String,
    val category: Category?,
    val items: List<ItemView>,
)

data class ManualResult(
    val transactionId: Long,
    val merchant: String,
    val amount: BigDecimal,
    val items: List<ItemView>,
)
