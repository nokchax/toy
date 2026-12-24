package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerItem
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerItemSource
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.exception.BotException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import java.math.BigDecimal

@SpringBootTest
@ActiveProfiles("test")
class LedgerPaymentToolsTest(
    @Autowired private val tools: LedgerPaymentTools,
    @Autowired private val questionTools: LedgerQuestionTools,
    @Autowired private val categoryTools: LedgerCategoryTools,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val itemRepository: LedgerItemRepository,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val ledger: LedgerToolsFixture,
) {
    @BeforeEach
    @AfterEach
    fun reset() = ledger.reset()

    @Test
    fun `분류 목록에서 고른 이름으로 결제와 품목의 분류를 바꾸고, 없는 분류는 거절한다`() {
        val saved = ledger.payment(Category("문화생활"))
        itemRepository.save(LedgerItem(saved.id, "볼펜 0.7", 2, null, "문화생활", null, null, LedgerItemSource.ANSWER))

        assertThat(categoryTools.categories()).contains("생활용품 > 필기구", "보험").doesNotContain("생활용품")

        val changed = tools.recategorize(saved.id, "생활용품 > 필기구")

        assertThat(changed.category).isEqualTo(Category("생활용품", "필기구"))
        assertThat(itemRepository.findAll().single().category).isEqualTo(Category("생활용품", "필기구"))
        assertThatThrownBy { tools.recategorize(saved.id, "없는 분류") }.isInstanceOf(BotException::class.java).hasMessageContaining("없는 분류")
    }

    @Test
    fun `품목을 통째로 바꾸고, 이름 · 개당 금액이 같은 품목은 한 줄로 합친다`() {
        val saved = ledger.payment()
        val pen = ItemInput("볼펜 0.7", null, BigDecimal("2100"), "생활용품 > 필기구", null)
        val discounted = ItemInput("유니볼 원", 1, BigDecimal("750"), "생활용품 > 필기구", null)

        val changed = tools.updateItems(
            saved.id,
            listOf(
                pen,
                ItemInput("유니볼 원", 1, BigDecimal("1800"), "생활용품 > 필기구", null),
                pen,
                ItemInput("유니볼 원", 2, BigDecimal("3600"), "생활용품 > 필기구", null),
                discounted,
                discounted,
            ),
        )

        assertThat(changed.items.map { Triple(it.name, it.quantity, it.amount?.toInt()) }).containsExactly(
            Triple("볼펜 0.7", 2, 4200),
            Triple("유니볼 원", 3, 5400),
            Triple("유니볼 원", 2, 1500),
        )
        assertThat(changed.category).isEqualTo(Category("생활용품", "필기구"))
        assertThatThrownBy { tools.updateItems(saved.id, listOf(pen.copy(category = "없는 분류"))) }.hasMessageContaining("없는 분류")
        assertThatThrownBy { tools.updateItems(saved.id, emptyList()) }.isInstanceOf(BotException::class.java)
    }

    @Test
    fun `가게 · 결제수단을 고치면 그 이름의 가게로 옮기고, 그 가게가 기억한 분류가 들어간다`() {
        val saved = ledger.payment()
        val station = ledger.merchant("풍덕천주유소", remembered = Category("교통/차량", "주유"))

        val changed = tools.editPayment(saved.id, " 풍덕천주유소 ", "현금")

        assertThat(changed.payment.merchant).isEqualTo("풍덕천주유소")
        assertThat(changed.payment.paymentMethod).isEqualTo("현금")
        assertThat(changed.category).isEqualTo(Category("교통/차량", "주유"))
        assertThat(transactionRepository.findById(saved.id).orElseThrow().merchantId).isEqualTo(station.id)

        assertThat(tools.editPayment(saved.id, null, "").payment.paymentMethod).isNull()
        assertThat(tools.editPayment(saved.id, "손세차장", null).payment.merchant).isEqualTo("손세차장")
        assertThat(merchantRepository.findAll().map { it.rawName }).contains("손세차장")
        assertThatThrownBy { tools.editPayment(saved.id, null, null) }.isInstanceOf(BotException::class.java).hasMessageContaining("바꿀 가게나 결제수단")
        assertThatThrownBy { tools.editPayment(saved.id, null, "가".repeat(33)) }.isInstanceOf(BotException::class.java).hasMessageContaining("32자")
    }

    @Test
    fun `가게를 고쳐도 결제에 있던 분류는 그대로고, 함께 준 결제수단이 틀리면 가게도 바뀌지 않는다`() {
        val saved = ledger.payment()
        tools.recategorize(saved.id, "보험")
        ledger.merchant("풍덕천주유소", remembered = Category("교통/차량", "주유"))

        assertThatThrownBy { tools.editPayment(saved.id, "풍덕천주유소", "가".repeat(33)) }.hasMessageContaining("32자")
        assertThat(transactionRepository.findById(saved.id).orElseThrow().merchantId).isEqualTo(saved.merchantId)
        assertThatThrownBy { tools.editPayment(saved.id, "  ", null) }.hasMessageContaining("가게 이름이 비었다옹")

        assertThat(tools.editPayment(saved.id, "풍덕천주유소", null).category).isEqualTo(Category("보험"))
    }

    @Test
    fun `결제를 취소로 표시하면 질문이 닫히고, 되살린 뒤 다시 물으면 보낼 차례가 된다`() {
        val saved = ledger.payment()
        val question = ledger.question(saved)

        assertThat(tools.cancelTransaction(saved.id).canceledAt).isNotNull()
        assertThat(questionRepository.findById(question.id).orElseThrow().status).isEqualTo(LedgerQuestionStatus.CANCELED)
        assertThatThrownBy { tools.cancelTransaction(saved.id) }.hasMessageContaining("이미 취소된")
        assertThatThrownBy { questionTools.reask(saved.id) }.hasMessageContaining("취소된 결제")

        assertThat(tools.restoreTransaction(saved.id).canceledAt).isNull()
        assertThat(questionTools.reask(saved.id).status).isEqualTo(LedgerQuestionStatus.WAITING)
        assertThatThrownBy { questionTools.reask(saved.id) }.hasMessageContaining("답을 기다리는")
    }

    @Test
    fun `취소하지 않은 결제는 되살리지 못한다`() {
        val saved = ledger.payment()

        assertThatThrownBy { tools.restoreTransaction(saved.id) }.hasMessageContaining("취소되지 않은 결제")
    }
}
