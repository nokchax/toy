package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.domain.ledger.LedgerItem
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerItemSource
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles

@SpringBootTest
@ActiveProfiles("test")
class LedgerPaymentDeletionToolsTest(
    @Autowired private val tools: LedgerPaymentDeletionTools,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val itemRepository: LedgerItemRepository,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val ledger: LedgerToolsFixture,
) {
    @BeforeEach
    @AfterEach
    fun reset() = ledger.reset()

    @Test
    fun `결제를 아예 지우면 결제 · 품목 · 질문이 없어지고, 직접 적은 결제는 되돌릴 원문이 없다`() {
        val saved = ledger.payment()
        itemRepository.save(LedgerItem(saved.id, "볼펜", 1, null, "생활용품", "필기구", null, LedgerItemSource.MANUAL))
        ledger.question(saved)

        val deleted = tools.deleteTransaction(saved.id)

        assertThat(deleted.rawMessageId).isNull()
        assertThat(deleted.payment.payment.merchant).isEqualTo("맥스 스토어")
        assertThat(transactionRepository.findAll()).isEmpty()
        assertThat(itemRepository.findAll()).isEmpty()
        assertThat(questionRepository.findAll()).isEmpty()
        assertThatThrownBy { tools.deleteTransaction(saved.id) }.hasMessageContaining("없는 결제")
        assertThatThrownBy { tools.restoreDeleted(999) }.hasMessageContaining("없는 원문")
    }
}
