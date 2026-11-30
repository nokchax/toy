package com.nokchax.toy.internal.mcp

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerItem
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerItemSource
import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.exception.BotException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import java.math.BigDecimal
import java.time.ZonedDateTime

@SpringBootTest
@ActiveProfiles("test")
class LedgerToolsTest(
    @Autowired private val tools: LedgerTools,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val itemRepository: LedgerItemRepository,
) {
    @Test
    fun `분류 목록에서 고른 이름으로 결제와 품목의 분류를 바꾸고, 없는 분류는 거절한다`() {
        itemRepository.deleteAll()
        transactionRepository.deleteAll()
        merchantRepository.deleteAll()
        val merchant = merchantRepository.save(LedgerMerchant(100L, "맥스 스토어", "맥스 스토어"))
        val payment = LedgerTransaction(100L, null, merchant.id, LedgerTransactionSource.MANUAL, ZonedDateTime.now(), BigDecimal("18100"), "KRW", null, 0)
        payment.categorize(Category("문화생활"))
        val saved = transactionRepository.save(payment)
        itemRepository.save(LedgerItem(saved.id, "볼펜 0.7", 2, null, "문화생활", null, null, LedgerItemSource.ANSWER))

        assertThat(tools.categories()).contains("생활용품 > 필기구", "보험").doesNotContain("생활용품")

        val changed = tools.recategorize(saved.id, "생활용품 > 필기구")

        assertThat(changed.category).isEqualTo(Category("생활용품", "필기구"))
        assertThat(itemRepository.findAll().single().category).isEqualTo(Category("생활용품", "필기구"))
        assertThatThrownBy { tools.recategorize(saved.id, "없는 분류") }.isInstanceOf(BotException::class.java).hasMessageContaining("없는 분류")

        itemRepository.deleteAll()
        transactionRepository.deleteAll()
        merchantRepository.deleteAll()
    }
}
