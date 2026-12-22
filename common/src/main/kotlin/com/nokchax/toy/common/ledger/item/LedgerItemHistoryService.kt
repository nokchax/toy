package com.nokchax.toy.common.ledger.item

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerItem
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerItemSource
import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.findOf
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.ZonedDateTime

/** 같은 가게 · 같은 금액의 지난 결제로 품목을 채운다 */
@Service
class LedgerItemHistoryService(
    private val questionRepository: LedgerQuestionRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val itemRepository: LedgerItemRepository,
    private val writer: LedgerItemWriter,
    private val reader: PaymentItemsReader,
) {
    private val log = KotlinLogging.logger {}

    /** 채우지 못하면 null. 그때는 사람에게 묻는다 */
    @Transactional
    fun fillFromHistory(questionId: Long, now: ZonedDateTime): PaymentItems? {
        val question = questionRepository.findById(questionId).orElse(null)?.takeIf { it.firstAskPending } ?: return null
        val transaction = transactionRepository.findById(question.transactionId).orElseThrow()
        val merchant = merchantRepository.findOf(transaction)?.takeIf { fillable(transaction, it) } ?: return null
        val past = pastPurchases(transaction, merchant)
        val latest = past.firstOrNull() ?: return null
        if (!allSame(past)) {
            log.info { "같은 가게 · 같은 금액의 지난 결제 품목이 여러 가지라 묻는다 (${past.size}건)" }
            return null
        }

        val items = latest.items.map { NewItem.of(it) }
        val answer = answerOf(latest.transactionId) ?: items.joinToString(", ") { it.label() }
        val saved = writer.replace(transaction, items, LedgerItemSource.HISTORY)
        question.answer(answer, now)
        question.markInterpreted(now)
        withLogFields(LogFields.TRANSACTION_ID to transaction.id) {
            log.info { "같은 가게 · 같은 금액의 지난 결제 #${latest.transactionId} 품목으로 채움 (품목 ${saved.size}개, 지난 결제 ${past.size}건이 같음)" }
        }
        return reader.read(transaction)
    }

    private fun fillable(transaction: LedgerTransaction, merchant: LedgerMerchant): Boolean = transaction.spending &&
        !transaction.canceled &&
        merchant.asks &&
        itemRepository.findAllByTransactionIdInOrderById(listOf(transaction.id)).isEmpty()

    /** 최근 것부터 */
    private fun pastPurchases(transaction: LedgerTransaction, merchant: LedgerMerchant): List<PastPurchase> {
        val candidates = transactionRepository.findTop20ByMerchantIdAndAmountAndCurrencyAndCanceledAtIsNullAndIdNotOrderByPaidAtDesc(
            merchant.id,
            transaction.amount,
            transaction.currency,
            transaction.id,
        )
        val itemsOf = itemRepository.findAllByTransactionIdInOrderById(candidates.map { it.id }).groupBy { it.transactionId }
        return candidates.mapNotNull { past -> itemsOf[past.id]?.let { PastPurchase(past.id, it) } }.take(LOOKBACK)
    }

    private fun allSame(past: List<PastPurchase>): Boolean = past.distinctBy { it.itemKeys() }.size == 1

    private fun answerOf(transactionId: Long): String? = questionRepository.findByTransactionId(transactionId)?.answerText?.takeIf { it.isNotBlank() }

    private fun NewItem.label(): String = if (quantity > 1) "$name ×$quantity" else name

    private class PastPurchase(val transactionId: Long, val items: List<LedgerItem>) {
        fun itemKeys(): Set<ItemKey> = items.map { ItemKey(it.name, it.quantity, it.category, it.memo) }.toSet()
    }

    private data class ItemKey(val name: String, val quantity: Int, val category: Category, val memo: String?)

    companion object {
        private const val LOOKBACK = 5
    }
}
