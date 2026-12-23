package com.nokchax.toy.common.ledger

import com.nokchax.toy.common.domain.ledger.LedgerChatMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerFxRateRepository
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerOrderRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerTagRepository
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposalRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionTagRepository
import org.springframework.stereotype.Component

/** 테스트가 남긴 가계부 기록을 비운다. 처음부터 들어 있는 분류 · 템플릿 · 필터는 건드리지 않는다 */
@Component
class LedgerCleaner(
    transactionTagRepository: LedgerTransactionTagRepository,
    tagRepository: LedgerTagRepository,
    orderRepository: LedgerOrderRepository,
    itemRepository: LedgerItemRepository,
    questionRepository: LedgerQuestionRepository,
    transactionRepository: LedgerTransactionRepository,
    merchantRepository: LedgerMerchantRepository,
    proposalRepository: LedgerTemplateProposalRepository,
    rawMessageRepository: LedgerRawMessageRepository,
    chatMessageRepository: LedgerChatMessageRepository,
    fxRateRepository: LedgerFxRateRepository,
) {
    private val repositories = listOf(
        transactionTagRepository,
        tagRepository,
        orderRepository,
        itemRepository,
        questionRepository,
        transactionRepository,
        merchantRepository,
        proposalRepository,
        rawMessageRepository,
        chatMessageRepository,
        fxRateRepository,
    )

    fun clear() = repositories.forEach { it.deleteAll() }
}
