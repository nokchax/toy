package com.nokchax.toy.common.ledger.item

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerItemSource
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerOrderRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.domain.ledger.findOf
import com.nokchax.toy.common.domain.ledger.findOrCreate
import com.nokchax.toy.common.domain.ledger.getInChat
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.trimToNull
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import com.nokchax.toy.common.ledger.question.LedgerQuestionService
import com.nokchax.toy.common.ledger.tag.LedgerTagService
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.ZonedDateTime

/** 결제를 직접 넣기 · 고치기 · 취소 · 지우기 */
@Service
class LedgerPaymentService(
    private val transactionRepository: LedgerTransactionRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val itemRepository: LedgerItemRepository,
    private val questionRepository: LedgerQuestionRepository,
    private val orderRepository: LedgerOrderRepository,
    private val rawMessageRepository: LedgerRawMessageRepository,
    private val categoryService: LedgerCategoryService,
    private val questionService: LedgerQuestionService,
    private val tagService: LedgerTagService,
    private val writer: LedgerItemWriter,
    private val reader: PaymentItemsReader,
) {
    private val log = KotlinLogging.logger {}

    @Transactional
    fun createManual(chatId: Long, merchantName: String, amount: BigDecimal, items: List<NewItem>, now: ZonedDateTime): ManualResult {
        val merchant = merchantRepository.findOrCreate(chatId, merchantName.trimToNull() ?: MANUAL_MERCHANT)
        val transaction = transactionRepository.save(manualTransaction(chatId, merchant.id, amount, now))
        val saved = writer.replace(transaction, items, LedgerItemSource.MANUAL)
        val tags = tagService.autoTag(transaction)
        logChange(transaction) { "수동 결제 만듦 (품목 ${saved.size}개)" }
        return ManualResult(transaction.id, merchant.displayName, amount, saved, tags)
    }

    @Transactional
    fun recategorize(chatId: Long, transactionId: Long, category: Category): PaymentItems {
        val transaction = transactionRepository.getInChat(chatId, transactionId)
        val resolved = categoryService.resolve(chatId, category.label)
        writer.recategorize(transaction, resolved)
        logChange(transaction) { "분류를 ${resolved.label} 로 바꿈" }
        return reader.read(transaction)
    }

    @Transactional
    fun editPayment(chatId: Long, transactionId: Long, merchant: String?, paymentMethod: String?): PaymentItems {
        if (merchant == null && paymentMethod == null) botError("바꿀 가게나 결제수단을 줘라옹")
        val transaction = transactionRepository.getInChat(chatId, transactionId)
        val changes = listOfNotNull(
            merchant?.let { changeMerchant(transaction, it) },
            paymentMethod?.let { changePaymentMethod(transaction, it) },
        )
        logChange(transaction) { "${changes.joinToString(", ")} 바꿈" }
        return reader.read(transaction)
    }

    @Transactional
    fun cancel(chatId: Long, transactionId: Long, now: ZonedDateTime): PaymentItems {
        val transaction = transactionRepository.getInChat(chatId, transactionId)
        if (transaction.canceled) botError("이미 취소된 결제다옹: #$transactionId")
        transaction.cancel(now)
        questionService.cancelFor(transaction.id)
        logChange(transaction) { "취소로 표시" }
        return reader.read(transaction)
    }

    @Transactional
    fun restore(chatId: Long, transactionId: Long): PaymentItems {
        val transaction = transactionRepository.getInChat(chatId, transactionId)
        if (!transaction.canceled) botError("취소되지 않은 결제다옹: #$transactionId")
        transaction.restore()
        logChange(transaction) { "취소를 되돌림" }
        return reader.read(transaction)
    }

    @Transactional
    fun delete(chatId: Long, transactionId: Long): DeletedPayment {
        val transaction = transactionRepository.getInChat(chatId, transactionId)
        val before = reader.read(transaction)
        deleteAttached(transaction.id)
        dismissRawMessage(transaction)
        transactionRepository.delete(transaction)
        logChange(transaction) { "결제를 지움 (원문 ${transaction.rawMessageId ?: "없음"})" }
        return DeletedPayment(before, transaction.rawMessageId)
    }

    private fun manualTransaction(chatId: Long, merchantId: Long, amount: BigDecimal, now: ZonedDateTime) = LedgerTransaction(
        chatId = chatId,
        rawMessageId = null,
        merchantId = merchantId,
        source = LedgerTransactionSource.MANUAL,
        paidAt = now,
        amount = amount,
        currency = LedgerTransaction.KRW,
        paymentMethod = null,
        installmentMonths = 0,
    )

    private fun changeMerchant(transaction: LedgerTransaction, name: String): String {
        val target = merchantRepository.findOrCreate(transaction.chatId, name.trimToNull() ?: botError("가게 이름이 비었다옹"))
        transaction.changeMerchant(target.id)
        if (transaction.category == null) target.category?.let { transaction.categorize(it) }
        return "가게를 ${target.displayName} 로"
    }

    /** 빈 글이면 결제수단을 지운다 */
    private fun changePaymentMethod(transaction: LedgerTransaction, text: String): String {
        val method = text.trimToNull()
        if (method != null && method.length > LedgerTransaction.PAYMENT_METHOD_LENGTH) botError("결제수단은 ${LedgerTransaction.PAYMENT_METHOD_LENGTH}자까지다옹")
        transaction.changePaymentMethod(method)
        return "결제수단을 ${method ?: "(없음)"} 로"
    }

    private fun deleteAttached(transactionId: Long) {
        itemRepository.deleteAllByTransactionId(transactionId)
        questionRepository.findByTransactionId(transactionId)?.let { questionRepository.delete(it) }
        orderRepository.findByTransactionId(transactionId)?.let { orderRepository.delete(it) }
        tagService.detachAll(transactionId)
    }

    /** 원문을 다시 처리해도 결제가 또 생기지 않게 한다 */
    private fun dismissRawMessage(transaction: LedgerTransaction) {
        val raw = rawMessageRepository.findOf(transaction) ?: return
        raw.dismiss("사람이 결제 아님으로 지움 (결제 #${transaction.id})")
    }

    private fun logChange(transaction: LedgerTransaction, message: () -> String) = withLogFields(LogFields.TRANSACTION_ID to transaction.id) { log.info(message) }

    companion object {
        private const val MANUAL_MERCHANT = "수동 입력"
    }
}
