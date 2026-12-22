package com.nokchax.toy.common.ledger.item

import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.findOf
import com.nokchax.toy.common.ledger.tag.LedgerTagService
import org.springframework.stereotype.Component

/** 결제 하나를 품목 · 답 · 태그와 함께 읽는다 */
@Component
class PaymentItemsReader(
    private val merchantRepository: LedgerMerchantRepository,
    private val questionRepository: LedgerQuestionRepository,
    private val itemRepository: LedgerItemRepository,
    private val tagService: LedgerTagService,
) {
    fun read(transaction: LedgerTransaction) = PaymentItems(
        transactionId = transaction.id,
        payment = paymentInfo(transaction),
        answer = questionRepository.findByTransactionId(transaction.id)?.answerText ?: "",
        category = transaction.category,
        items = itemRepository.findAllByTransactionIdInOrderById(listOf(transaction.id)).map { ItemView.of(it) },
        canceledAt = transaction.canceledAt,
        rawMessageId = transaction.rawMessageId,
        tags = tagService.namesOf(listOf(transaction.id))[transaction.id].orEmpty(),
    )

    fun paymentInfo(transaction: LedgerTransaction): PaymentInfo = PaymentInfo.of(transaction, merchantRepository.findOf(transaction))
}
