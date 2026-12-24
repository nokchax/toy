package com.nokchax.toy.common.ledger.item

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.findOrCreate
import com.nokchax.toy.common.domain.ledger.getInChat
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.trimToNull
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import com.nokchax.toy.common.ledger.question.LedgerQuestionService
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.ZonedDateTime

/** 이미 있는 결제 고치기 · 취소 표시 */
@Service
class LedgerPaymentService(
    private val transactionRepository: LedgerTransactionRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val categoryService: LedgerCategoryService,
    private val questionService: LedgerQuestionService,
    private val writer: LedgerItemWriter,
    private val reader: PaymentItemsReader,
) {
    private val log = KotlinLogging.logger {}

    @Transactional
    fun recategorize(chatId: Long, transactionId: Long, category: Category): PaymentItems {
        val transaction = transactionRepository.getInChat(chatId, transactionId)
        val resolved = categoryService.resolve(chatId, category.label)
        writer.recategorize(transaction, resolved)
        log.paymentChanged(transaction) { "분류를 ${resolved.label} 로 바꿈" }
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
        log.paymentChanged(transaction) { "${changes.joinToString(", ")} 바꿈" }
        return reader.read(transaction)
    }

    @Transactional
    fun cancel(chatId: Long, transactionId: Long, now: ZonedDateTime): PaymentItems {
        val transaction = transactionRepository.getInChat(chatId, transactionId)
        if (transaction.canceled) botError("이미 취소된 결제다옹: #$transactionId")
        transaction.cancel(now)
        questionService.cancelFor(transaction.id)
        log.paymentChanged(transaction) { "취소로 표시" }
        return reader.read(transaction)
    }

    @Transactional
    fun restore(chatId: Long, transactionId: Long): PaymentItems {
        val transaction = transactionRepository.getInChat(chatId, transactionId)
        if (!transaction.canceled) botError("취소되지 않은 결제다옹: #$transactionId")
        transaction.restore()
        log.paymentChanged(transaction) { "취소를 되돌림" }
        return reader.read(transaction)
    }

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
}
