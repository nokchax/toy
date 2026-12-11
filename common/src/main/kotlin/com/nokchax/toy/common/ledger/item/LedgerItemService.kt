package com.nokchax.toy.common.ledger.item

import com.nokchax.toy.common.domain.ledger.Category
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
import com.nokchax.toy.common.domain.ledger.findOrCreate
import com.nokchax.toy.common.domain.ledger.getInChat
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

    @Transactional(readOnly = true)
    fun pendingInterpretations(): List<InterpretTask> = questionRepository
        .findTop10ByStatusAndInterpretedAtIsNullAndInterpretAttemptsLessThanOrderByAnsweredAt(LedgerQuestionStatus.ANSWERED, LedgerQuestion.MAX_INTERPRET_ATTEMPTS)
        .map { question ->
            val transaction = transactionRepository.findById(question.transactionId).orElseThrow()
            InterpretTask(question.id, transaction.id, question.chatId, question.telegramMessageId, paymentInfo(transaction), question.answerText ?: "")
        }

    @Transactional
    fun saveInterpretation(questionId: Long, items: List<NewItem>, now: ZonedDateTime): List<ItemView> {
        val question = questionRepository.findById(questionId).orElseThrow()
        val transaction = transactionRepository.findById(question.transactionId).orElseThrow()
        val saved = replaceItems(transaction, items, LedgerItemSource.ANSWER)
        question.markInterpreted(now)
        return saved
    }

    @Transactional
    fun fillFromHistory(questionId: Long, now: ZonedDateTime): PaymentItems? {
        val question = questionRepository.findById(questionId).orElse(null)?.takeIf { it.firstAskPending } ?: return null
        val transaction = transactionRepository.findById(question.transactionId).orElseThrow()
        val merchant = merchantOf(transaction)?.takeIf { fillable(transaction, it) } ?: return null
        val past = pastPurchases(transaction, merchant)
        val (latestId, latestItems) = past.firstOrNull() ?: return null
        if (past.map { (_, items) -> items.map { HistoryKey(it.name, it.quantity, it.category, it.memo) }.toSet() }.distinct().size != 1) {
            log.info { "같은 가게 · 같은 금액의 지난 결제 품목이 여러 가지라 묻는다 (${past.size}건)" }
            return null
        }

        val items = latestItems.map { NewItem(it.name, it.quantity, it.amount, it.category, it.memo) }
        val answer = questionRepository.findByTransactionId(latestId)?.answerText?.takeIf { it.isNotBlank() }
            ?: items.joinToString(", ") { if (it.quantity > 1) "${it.name} ×${it.quantity}" else it.name }
        val saved = replaceItems(transaction, items, LedgerItemSource.HISTORY)
        question.answer(answer, now)
        question.markInterpreted(now)
        changed(transaction) { "같은 가게 · 같은 금액의 지난 결제 #$latestId 품목으로 채움 (품목 ${saved.size}개, 지난 결제 ${past.size}건이 같음)" }
        return view(transaction)
    }

    private fun fillable(transaction: LedgerTransaction, merchant: LedgerMerchant): Boolean = transaction.spending &&
        !transaction.canceled &&
        merchant.asks &&
        itemRepository.findAllByTransactionIdInOrderById(listOf(transaction.id)).isEmpty()

    private fun pastPurchases(transaction: LedgerTransaction, merchant: LedgerMerchant): List<Pair<Long, List<LedgerItem>>> {
        val candidates = transactionRepository.findTop20ByMerchantIdAndAmountAndCurrencyAndCanceledAtIsNullAndIdNotOrderByPaidAtDesc(
            merchant.id,
            transaction.amount,
            transaction.currency,
            transaction.id,
        )
        val itemsOf = itemRepository.findAllByTransactionIdInOrderById(candidates.map { it.id }).groupBy { it.transactionId }
        return candidates.mapNotNull { t -> itemsOf[t.id]?.let { t.id to it } }.take(HISTORY_LOOKBACK)
    }

    @Transactional
    fun interpretFailed(questionId: Long, error: String, giveUp: Boolean) {
        questionRepository.findById(questionId).orElseThrow().interpretFailed(error, giveUp)
    }

    @Transactional
    fun createManual(chatId: Long, merchantName: String, amount: BigDecimal, items: List<NewItem>, now: ZonedDateTime): ManualResult {
        val merchant = merchantRepository.findOrCreate(chatId, merchantName.trim().ifEmpty { "수동 입력" })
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

    @Transactional(readOnly = true)
    fun paymentItems(chatId: Long, transactionId: Long): PaymentItems = view(transactionRepository.getInChat(chatId, transactionId))

    @Transactional
    fun revise(chatId: Long, transactionId: Long, items: List<NewItem>): PaymentItems {
        val transaction = transactionRepository.getInChat(chatId, transactionId)
        val saved = replaceItems(transaction, items, LedgerItemSource.ANSWER)
        changed(transaction) { "품목을 ${saved.size}개로 고침" }
        return view(transaction)
    }

    @Transactional
    fun recategorize(chatId: Long, transactionId: Long, category: Category): PaymentItems {
        val transaction = transactionRepository.getInChat(chatId, transactionId)
        val resolved = categoryService.resolve(chatId, category.label)
        itemRepository.findAllByTransactionIdInOrderById(listOf(transaction.id)).forEach { it.categorize(resolved) }
        transaction.categorize(resolved)
        rememberCategory(transaction)
        changed(transaction) { "분류를 ${resolved.label} 로 바꿈" }
        return view(transaction)
    }

    @Transactional
    fun editPayment(chatId: Long, transactionId: Long, merchant: String?, paymentMethod: String?): PaymentItems {
        if (merchant == null && paymentMethod == null) botError("바꿀 가게나 결제수단을 줘라옹")
        val transaction = transactionRepository.getInChat(chatId, transactionId)
        val changes = listOfNotNull(
            merchant?.let { changeMerchant(transaction, it) },
            paymentMethod?.let { changePaymentMethod(transaction, it) },
        )
        changed(transaction) { "${changes.joinToString(", ")} 바꿈" }
        return view(transaction)
    }

    private fun changeMerchant(transaction: LedgerTransaction, name: String): String {
        val target = merchantRepository.findOrCreate(transaction.chatId, name.trim().ifEmpty { botError("가게 이름이 비었다옹") })
        transaction.changeMerchant(target.id)
        if (transaction.category == null) target.category?.let { transaction.categorize(it) }
        return "가게를 ${target.displayName} 로"
    }

    private fun changePaymentMethod(transaction: LedgerTransaction, method: String): String {
        val trimmed = method.trim().ifEmpty { null }
        if (trimmed != null && trimmed.length > LedgerTransaction.PAYMENT_METHOD_LENGTH) botError("결제수단은 ${LedgerTransaction.PAYMENT_METHOD_LENGTH}자까지다옹")
        transaction.changePaymentMethod(trimmed)
        return "결제수단을 ${trimmed ?: "(없음)"} 로"
    }

    @Transactional
    fun cancel(chatId: Long, transactionId: Long, now: ZonedDateTime): PaymentItems {
        val transaction = transactionRepository.getInChat(chatId, transactionId)
        if (transaction.canceled) botError("이미 취소된 결제다옹: #$transactionId")
        transaction.cancel(now)
        questionService.cancelFor(transaction.id)
        changed(transaction) { "취소로 표시" }
        return view(transaction)
    }

    @Transactional
    fun restore(chatId: Long, transactionId: Long): PaymentItems {
        val transaction = transactionRepository.getInChat(chatId, transactionId)
        if (!transaction.canceled) botError("취소되지 않은 결제다옹: #$transactionId")
        transaction.restore()
        changed(transaction) { "취소를 되돌림" }
        return view(transaction)
    }

    @Transactional
    fun delete(chatId: Long, transactionId: Long): DeletedPayment {
        val transaction = transactionRepository.getInChat(chatId, transactionId)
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

    private fun rememberCategory(transaction: LedgerTransaction) {
        val category = transaction.category ?: return
        merchantOf(transaction)?.remember(category)
    }

    private fun merchantOf(transaction: LedgerTransaction): LedgerMerchant? = transaction.merchantId?.let { merchantRepository.findById(it).orElse(null) }

    private fun paymentInfo(transaction: LedgerTransaction) = PaymentInfo(
        merchant = merchantOf(transaction)?.displayName ?: "(가맹점 모름)",
        amount = transaction.amount,
        currency = transaction.currency,
        paidAt = transaction.paidAt,
        paymentMethod = transaction.paymentMethod,
        refund = transaction.refund,
    )

    private fun changed(transaction: LedgerTransaction, message: () -> String) = withLogFields(LogFields.TRANSACTION_ID to transaction.id) { log.info(message) }

    private fun view(transaction: LedgerTransaction) = PaymentItems(
        transactionId = transaction.id,
        payment = paymentInfo(transaction),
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
                category = categoryService.resolve(transaction.chatId, it.category.label),
                memo = it.memo?.trim()?.ifEmpty { null }?.ellipsis(LedgerItem.MEMO_LENGTH),
            )
        }
        val saved = itemRepository.saveAll(
            mergeSame(normalized).map { LedgerItem(transaction.id, it.name, it.quantity, it.amount, it.category.major, it.category.minor, it.memo, source) },
        )
        transaction.categorize((saved.maxByOrNull { it.amount ?: BigDecimal.ZERO } ?: saved.firstOrNull())?.category)
        rememberCategory(transaction)
        return saved.map { ItemView.of(it) }
    }

    companion object {
        const val HISTORY_LOOKBACK = 5

        private data class HistoryKey(val name: String, val quantity: Int, val category: Category, val memo: String?)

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
    val refund: Boolean = false,
)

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

data class PaymentItems(
    val transactionId: Long,
    val payment: PaymentInfo,
    val answer: String,
    val category: Category?,
    val items: List<ItemView>,
    val canceledAt: ZonedDateTime?,
    val rawMessageId: Long?,
    val tags: List<String>,
)

data class ManualResult(
    val transactionId: Long,
    val merchant: String,
    val amount: BigDecimal,
    val items: List<ItemView>,
    val tags: List<String>,
)

data class DeletedPayment(
    val payment: PaymentItems,
    val rawMessageId: Long?,
)
