package com.nokchax.toy.common.ledger.item

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerAskPolicy
import com.nokchax.toy.common.domain.ledger.LedgerItem
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerItemSource
import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerOrderRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestion
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import com.nokchax.toy.common.ledger.question.LedgerQuestionService
import com.nokchax.toy.common.ledger.tag.LedgerTagService
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.math.RoundingMode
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
    private val questionService: LedgerQuestionService,
    private val orderRepository: LedgerOrderRepository,
    private val rawMessageRepository: LedgerRawMessageRepository,
    private val tagService: LedgerTagService,
) {
    private val log = KotlinLogging.logger {}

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

    /**
     * 질문을 보내기 직전에 부른다. 같은 가게 · 같은 금액 · 같은 통화의 지난 결제(취소 제외, 품목이 있는 최근 [HISTORY_LOOKBACK] 건)가
     * 모두 같은 품목(이름 · 수량 · 분류 · 메모)이면 묻지 않고 그 품목으로 채운다. 한 번이라도 다르게 샀거나 지난 품목이 없으면 null (그대로 묻는다).
     * 처음 나가는 질문만 채운다: 다시 묻기(이미 보냈거나 답·품목이 있는 결제)와 안 묻기로 한 가게는 사람이 묻기를 원한 것이라 건드리지 않는다.
     * 채우면 질문은 답한 것(해석까지 끝난 것)이 되고, 답은 지난 결제의 답을 그대로 쓴다.
     */
    @Transactional
    fun fillFromHistory(questionId: Long, now: ZonedDateTime): PaymentItems? {
        val question = questionRepository.findById(questionId).orElse(null) ?: return null
        if (question.status != LedgerQuestionStatus.WAITING || question.telegramMessageId != null || question.answerText != null) return null
        val transaction = transactionRepository.findById(question.transactionId).orElseThrow()
        if (transaction.amount.signum() <= 0 || transaction.canceledAt != null) return null
        val merchant = transaction.merchantId?.let { merchantRepository.findById(it).orElse(null) } ?: return null
        if (merchant.askPolicy == LedgerAskPolicy.NEVER) return null
        if (itemRepository.findAllByTransactionIdInOrderById(listOf(transaction.id)).isNotEmpty()) return null

        val candidates = transactionRepository.findTop20ByMerchantIdAndAmountAndCurrencyAndCanceledAtIsNullAndIdNotOrderByPaidAtDesc(
            merchant.id,
            transaction.amount,
            transaction.currency,
            transaction.id,
        )
        val itemsOf = itemRepository.findAllByTransactionIdInOrderById(candidates.map { it.id }).groupBy { it.transactionId }
        val past = candidates.filter { it.id in itemsOf }.take(HISTORY_LOOKBACK)
        val latest = past.firstOrNull() ?: return null
        val sets = past.map { t -> itemsOf.getValue(t.id).map { HistoryKey(it.name, it.quantity, it.category, it.memo) }.toSet() }
        if (sets.distinct().size != 1) {
            log.info { "같은 가게 · 같은 금액의 지난 결제 품목이 여러 가지라 묻는다 (${past.size}건)" }
            return null
        }

        val items = itemsOf.getValue(latest.id).map { NewItem(it.name, it.quantity, it.amount, it.category, it.memo) }
        val answer = questionRepository.findByTransactionId(latest.id)?.answerText?.takeIf { it.isNotBlank() }
            ?: items.joinToString(", ") { if (it.quantity > 1) "${it.name} ×${it.quantity}" else it.name }
        val saved = replaceItems(transaction, items, LedgerItemSource.HISTORY)
        question.answer(answer, now)
        question.markInterpreted(now)
        changed(transaction) { "같은 가게 · 같은 금액의 지난 결제 #${latest.id} 품목으로 채움 (품목 ${saved.size}개, 지난 결제 ${past.size}건이 같음)" }
        return view(transaction)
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
        val saved = replaceItems(transaction, items, LedgerItemSource.MANUAL)
        val tags = tagService.autoTag(transaction)
        withLogFields(LogFields.TRANSACTION_ID to transaction.id) { log.info { "수동 결제 만듦 (품목 ${saved.size}개)" } }
        return ManualResult(transaction.id, merchant.displayName, amount, saved, tags)
    }

    /** 결제와 그 품목 (분류 바꾸기 화면) */
    @Transactional(readOnly = true)
    fun paymentItems(chatId: Long, transactionId: Long): PaymentItems = view(transaction(chatId, transactionId))

    /** 자연어로 고친 품목으로 바꾼다 (bot 이 Claude 로 고친 목록을 만든다) */
    @Transactional
    fun revise(chatId: Long, transactionId: Long, items: List<NewItem>): PaymentItems {
        val transaction = transaction(chatId, transactionId)
        val saved = replaceItems(transaction, items, LedgerItemSource.ANSWER)
        changed(transaction) { "품목을 ${saved.size}개로 고침" }
        return view(transaction)
    }

    /** 결제의 분류를 사람이 고른 것으로 바꾼다. 품목이 여러 개면 모두 같은 분류로 */
    @Transactional
    fun recategorize(chatId: Long, transactionId: Long, category: Category): PaymentItems {
        val transaction = transaction(chatId, transactionId)
        val resolved = categoryService.resolve(chatId, category.label)
        itemRepository.findAllByTransactionIdInOrderById(listOf(transaction.id)).forEach { it.categorize(resolved) }
        transaction.categorize(resolved)
        rememberCategory(transaction)
        changed(transaction) { "분류를 ${resolved.label} 로 바꿈" }
        return view(transaction)
    }

    /**
     * 결제의 가게 · 결제수단을 고친다 (알림에서 잘못 읽었거나 사람이 바꾸고 싶을 때). 넘긴 것만 바꾼다.
     * 가게는 그 이름의 가게로 옮긴다 (없으면 만든다). 분류가 없는 결제면 그 가게가 기억한 분류를 넣는다.
     * 결제수단을 "" 로 넘기면 지운다 (모름).
     */
    @Transactional
    fun editPayment(chatId: Long, transactionId: Long, merchant: String?, paymentMethod: String?): PaymentItems {
        if (merchant == null && paymentMethod == null) botError("바꿀 가게나 결제수단을 줘라옹")
        val transaction = transaction(chatId, transactionId)
        val changes = mutableListOf<String>()
        merchant?.let { name ->
            val trimmed = name.trim().ifEmpty { botError("가게 이름이 비었다옹") }
            val target = merchantRepository.findByChatIdAndRawName(chatId, trimmed.ellipsis(LedgerMerchant.RAW_NAME_LENGTH))
                ?: merchantRepository.save(LedgerMerchant(chatId, trimmed.ellipsis(LedgerMerchant.RAW_NAME_LENGTH), trimmed.ellipsis(LedgerMerchant.DISPLAY_NAME_LENGTH)))
            transaction.changeMerchant(target.id)
            if (transaction.category == null) target.category?.let { transaction.categorize(it) }
            changes += "가게를 ${target.displayName} 로"
        }
        paymentMethod?.let { method ->
            val trimmed = method.trim().ifEmpty { null }
            if (trimmed != null && trimmed.length > LedgerTransaction.PAYMENT_METHOD_LENGTH) botError("결제수단은 ${LedgerTransaction.PAYMENT_METHOD_LENGTH}자까지다옹")
            transaction.changePaymentMethod(trimmed)
            changes += "결제수단을 ${trimmed ?: "(없음)"} 로"
        }
        changed(transaction) { "${changes.joinToString(", ")} 바꿈" }
        return view(transaction)
    }

    /** 잘못 들어온 결제를 취소로 표시한다 (지우지 않는다. 합계에서 빠지고, 답하지 않은 질문은 닫는다) */
    @Transactional
    fun cancel(chatId: Long, transactionId: Long, now: ZonedDateTime): PaymentItems {
        val transaction = transaction(chatId, transactionId)
        if (transaction.canceledAt != null) botError("이미 취소된 결제다옹: #$transactionId")
        transaction.cancel(now)
        questionService.cancelFor(transaction.id)
        changed(transaction) { "취소로 표시" }
        return view(transaction)
    }

    /** 취소를 되돌린다. 닫힌 질문은 그대로라 필요하면 다시 묻는다 */
    @Transactional
    fun restore(chatId: Long, transactionId: Long): PaymentItems {
        val transaction = transaction(chatId, transactionId)
        if (transaction.canceledAt == null) botError("취소되지 않은 결제다옹: #$transactionId")
        transaction.restore()
        changed(transaction) { "취소를 되돌림" }
        return view(transaction)
    }

    /**
     * 결제를 아예 지운다 (결제 · 품목 · 질문 · 주문 연결). 결제가 아닌 알림이 결제로 들어왔을 때.
     * 알림 원문은 DISMISSED 로 남겨 다시 처리해도 결제로 만들지 않는다. 되돌리려면 원문을 다시 처리한다 (LedgerIngestService.restoreDismissed).
     * 직접 적은 결제는 원문이 없어 되돌릴 수 없다. 카드 취소는 지우지 않고 취소로 남긴다 (cancel)
     */
    @Transactional
    fun delete(chatId: Long, transactionId: Long): DeletedPayment {
        val transaction = transaction(chatId, transactionId)
        val before = view(transaction)
        itemRepository.deleteAllByTransactionId(transaction.id)
        questionRepository.findByTransactionId(transaction.id)?.let { questionRepository.delete(it) }
        orderRepository.findByTransactionId(transaction.id)?.let { orderRepository.delete(it) }
        tagService.detachAll(transaction.id)
        transaction.rawMessageId?.let { rawMessageRepository.findById(it).orElse(null) }?.dismiss("사람이 결제 아님으로 지움 (결제 #${transaction.id})")
        transactionRepository.delete(transaction)
        changed(transaction) { "결제를 지움 (원문 ${transaction.rawMessageId ?: "없음"})" }
        return DeletedPayment(before, transaction.rawMessageId)
    }

    /** 정한 분류를 가게에 기억한다 (다음 결제를 처음부터 이 분류로) */
    private fun rememberCategory(transaction: LedgerTransaction) {
        val category = transaction.category ?: return
        transaction.merchantId?.let { merchantRepository.findById(it).orElse(null) }?.remember(category)
    }

    private fun changed(transaction: LedgerTransaction, message: () -> String) = withLogFields(LogFields.TRANSACTION_ID to transaction.id) { log.info(message) }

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
        canceledAt = transaction.canceledAt,
        rawMessageId = transaction.rawMessageId,
        tags = tagService.namesOf(listOf(transaction.id))[transaction.id].orEmpty(),
    )

    private fun replaceItems(transaction: LedgerTransaction, items: List<NewItem>, source: LedgerItemSource): List<ItemView> {
        itemRepository.deleteAllByTransactionId(transaction.id)
        val normalized = items.map {
            NewItem(
                name = it.name.trim().ifEmpty { "(이름 없음)" }.ellipsis(LedgerItem.NAME_LENGTH),
                quantity = it.quantity.coerceAtLeast(1),
                amount = it.amount?.takeIf { amount -> amount.signum() > 0 },
                // LLM 이 목록에 없는 이름을 내면 가장 가까운 분류로 맞춘다 (소분류 → 대분류 → 기타)
                category = categoryService.resolve(transaction.chatId, it.category.label),
                memo = it.memo?.trim()?.ifEmpty { null }?.ellipsis(LedgerItem.MEMO_LENGTH),
            )
        }
        val saved = itemRepository.saveAll(
            mergeSame(normalized).map {
                LedgerItem(
                    transactionId = transaction.id,
                    name = it.name,
                    quantity = it.quantity,
                    amount = it.amount,
                    categoryMajor = it.category.major,
                    categoryMinor = it.category.minor,
                    memo = it.memo,
                    source = source,
                )
            },
        )
        // 대표 분류: 금액이 가장 큰 품목. 금액을 모르면 첫 품목
        transaction.categorize((saved.maxByOrNull { it.amount ?: BigDecimal.ZERO } ?: saved.firstOrNull())?.category)
        rememberCategory(transaction)
        return saved.map { ItemView.of(it) }
    }

    companion object {
        /** 지난 품목으로 채울 때 비교하는 최근 결제 수 */
        const val HISTORY_LOOKBACK = 5

        private data class HistoryKey(val name: String, val quantity: Int, val category: Category, val memo: String?)

        /**
         * 이름 · 개당 금액 · 분류 · 메모가 같은 품목은 수량과 금액을 더해 한 줄로 합친다 (주문내역은 같은 상품을 한 개씩 따로 적는다).
         * 개당 금액이 다르면 (할인 등) 따로 둔다. 처음 나온 순서를 지킨다.
         */
        internal fun mergeSame(items: List<NewItem>): List<NewItem> = items
            .groupBy { MergeKey(it.name, it.amount?.divide(it.quantity.toBigDecimal(), 2, RoundingMode.HALF_UP)?.stripTrailingZeros(), it.category, it.memo) }
            .values
            .map { same ->
                same.reduce { merged, next ->
                    merged.copy(quantity = merged.quantity + next.quantity, amount = merged.amount?.let { amount -> next.amount?.let { amount + it } })
                }
            }

        private data class MergeKey(val name: String, val unitPrice: BigDecimal?, val category: Category, val memo: String?)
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
    /** 취소된 결제면 취소 시각 */
    val canceledAt: ZonedDateTime?,
    /** 알림에서 만든 결제면 원문 id. 직접 적은 결제는 null (지우면 되돌릴 수 없다) */
    val rawMessageId: Long?,
    /** 붙은 태그 이름 */
    val tags: List<String>,
)

data class ManualResult(
    val transactionId: Long,
    val merchant: String,
    val amount: BigDecimal,
    val items: List<ItemView>,
    /** 기간이 맞아 자동으로 붙은 태그 */
    val tags: List<String>,
)

/** 지운 결제. 원문이 있으면(알림에서 만든 결제) 그 원문으로 되돌릴 수 있다 */
data class DeletedPayment(
    val payment: PaymentItems,
    val rawMessageId: Long?,
)
