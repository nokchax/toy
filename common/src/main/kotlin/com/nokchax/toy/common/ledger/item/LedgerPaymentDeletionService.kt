package com.nokchax.toy.common.ledger.item

import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerOrderRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.findOf
import com.nokchax.toy.common.domain.ledger.getInChat
import com.nokchax.toy.common.ledger.tag.LedgerTagService
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 결제를 딸린 품목 · 질문 · 주문 연결 · 태그와 함께 아예 지운다 */
@Service
class LedgerPaymentDeletionService(
    private val transactionRepository: LedgerTransactionRepository,
    private val itemRepository: LedgerItemRepository,
    private val questionRepository: LedgerQuestionRepository,
    private val orderRepository: LedgerOrderRepository,
    private val rawMessageRepository: LedgerRawMessageRepository,
    private val tagService: LedgerTagService,
    private val reader: PaymentItemsReader,
) {
    private val log = KotlinLogging.logger {}

    @Transactional
    fun delete(chatId: Long, transactionId: Long): DeletedPayment {
        val transaction = transactionRepository.getInChat(chatId, transactionId)
        val before = reader.read(transaction)
        deleteAttached(transaction.id)
        dismissRawMessage(transaction)
        transactionRepository.delete(transaction)
        log.paymentChanged(transaction) { "결제를 지움 (원문 ${transaction.rawMessageId ?: "없음"})" }
        return DeletedPayment(before, transaction.rawMessageId)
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
}
