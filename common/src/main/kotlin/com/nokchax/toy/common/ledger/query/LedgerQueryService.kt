package com.nokchax.toy.common.ledger.query

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerItem
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerQuestion
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.ledger.item.ItemView
import com.nokchax.toy.common.ledger.tag.LedgerTagService
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.time.ZonedDateTime

@Service
class LedgerQueryService(
    private val rawMessageRepository: LedgerRawMessageRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val questionRepository: LedgerQuestionRepository,
    private val itemRepository: LedgerItemRepository,
    private val tagService: LedgerTagService,
) {

    fun rawMessages(chatId: Long, status: LedgerParseStatus? = null): List<RawMessageView> {
        val messages = status?.let { rawMessageRepository.findTop100ByChatIdAndParseStatusOrderByIdDesc(chatId, it) } ?: rawMessageRepository.findTop100ByChatIdOrderByIdDesc(chatId)
        return messages.map { RawMessageView.of(it) }
    }

    /** 최근 것부터 500건까지 */
    fun transactions(chatId: Long, since: ZonedDateTime): List<TransactionView> = views(transactionRepository.findTop500ByChatIdAndPaidAtGreaterThanEqualOrderByPaidAtDesc(chatId, since))

    /** [from] 부터 [to] 전까지 모두, 최근 것부터 */
    fun transactionsBetween(chatId: Long, from: ZonedDateTime, to: ZonedDateTime): List<TransactionView> = views(transactionRepository.findAllByChatIdAndPaidAtGreaterThanEqualAndPaidAtLessThanOrderByPaidAtDesc(chatId, from, to))

    private fun views(transactions: List<LedgerTransaction>): List<TransactionView> {
        val ids = transactions.map { it.id }
        val merchants = merchantRepository.findAllById(transactions.mapNotNull { it.merchantId }.toSet()).associateBy { it.id }
        val questions = questionRepository.findAllByTransactionIdIn(ids).associateBy { it.transactionId }
        val items = itemRepository.findAllByTransactionIdInOrderById(ids).groupBy { it.transactionId }
        val tags = tagService.namesOf(ids)
        return transactions.map {
            TransactionView.of(
                transaction = it,
                merchant = it.merchantId?.let { id -> merchants[id] },
                question = questions[it.id],
                items = items[it.id].orEmpty(),
                tags = tags[it.id].orEmpty(),
            )
        }
    }
}

data class RawMessageView(
    val id: Long,
    val receivedAt: ZonedDateTime,
    val sender: String?,
    val body: String,
    val parseStatus: LedgerParseStatus,
    val parseError: String?,
) {
    companion object {
        fun of(raw: LedgerRawMessage) = RawMessageView(raw.id, raw.receivedAt, raw.sender, raw.body, raw.parseStatus, raw.parseError)
    }
}

data class TransactionView(
    val id: Long,
    val paidAt: ZonedDateTime,
    val amount: BigDecimal,
    val currency: String,
    val amountKrw: BigDecimal?,
    val fxRate: BigDecimal?,
    val merchant: String?,
    val paymentMethod: String?,
    val installmentMonths: Int,
    val canceledAt: ZonedDateTime?,
    val rawMessageId: Long?,
    val questionStatus: LedgerQuestionStatus?,
    val answer: String?,
    val source: LedgerTransactionSource,
    val category: Category?,
    val items: List<ItemView>,
    val tags: List<String>,
) {
    companion object {
        fun of(transaction: LedgerTransaction, merchant: LedgerMerchant?, question: LedgerQuestion?, items: List<LedgerItem>, tags: List<String>) = TransactionView(
            id = transaction.id,
            paidAt = transaction.paidAt,
            amount = transaction.amount,
            currency = transaction.currency,
            amountKrw = transaction.amountKrw,
            fxRate = transaction.fxRate,
            merchant = merchant?.displayName,
            paymentMethod = transaction.paymentMethod,
            installmentMonths = transaction.installmentMonths,
            canceledAt = transaction.canceledAt,
            rawMessageId = transaction.rawMessageId,
            questionStatus = question?.status,
            answer = question?.answerText,
            source = transaction.source,
            category = transaction.category,
            items = items.map { ItemView.of(it) },
            tags = tags,
        )
    }
}
