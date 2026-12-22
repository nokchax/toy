package com.nokchax.toy.common.ledger.query

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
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

    fun transactions(chatId: Long, since: ZonedDateTime): List<TransactionView> {
        val transactions = transactionRepository.findTop500ByChatIdAndPaidAtGreaterThanEqualOrderByPaidAtDesc(chatId, since)
        val ids = transactions.map { it.id }
        val merchants = merchantRepository.findAllById(transactions.mapNotNull { it.merchantId }.toSet()).associateBy { it.id }
        val questions = questionRepository.findAllByTransactionIdIn(ids).associateBy { it.transactionId }
        val items = itemRepository.findAllByTransactionIdInOrderById(ids).groupBy { it.transactionId }
        val tags = tagService.namesOf(ids)
        return transactions.map {
            TransactionView(
                id = it.id,
                paidAt = it.paidAt,
                amount = it.amount,
                currency = it.currency,
                amountKrw = it.amountKrw,
                fxRate = it.fxRate,
                merchant = it.merchantId?.let { id -> merchants[id]?.displayName },
                paymentMethod = it.paymentMethod,
                installmentMonths = it.installmentMonths,
                canceledAt = it.canceledAt,
                rawMessageId = it.rawMessageId,
                questionStatus = questions[it.id]?.status,
                answer = questions[it.id]?.answerText,
                source = it.source,
                category = it.category,
                items = items[it.id].orEmpty().map { item -> ItemView.of(item) },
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
)
