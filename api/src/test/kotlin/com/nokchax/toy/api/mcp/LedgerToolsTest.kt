package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerCategoryRepository
import com.nokchax.toy.common.domain.ledger.LedgerItem
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerItemSource
import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestion
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawSource
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposal
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposalRepository
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposalStatus
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.domain.ledger.LedgerTransactionTagRepository
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.function.sha256
import com.nokchax.toy.common.ledger.LedgerCleaner
import com.nokchax.toy.common.ledger.category.resetTestCategories
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.format.DateTimeParseException

@SpringBootTest
@ActiveProfiles("test")
class LedgerToolsTest(
    @Autowired private val paymentTools: LedgerPaymentTools,
    @Autowired private val questionTools: LedgerQuestionTools,
    @Autowired private val categoryTools: LedgerCategoryTools,
    @Autowired private val tagTools: LedgerTagTools,
    @Autowired private val templateTools: LedgerTemplateTools,
    @Autowired private val reportTools: LedgerReportTools,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val itemRepository: LedgerItemRepository,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val transactionTagRepository: LedgerTransactionTagRepository,
    @Autowired private val clock: Clock,
    @Autowired private val categoryRepository: LedgerCategoryRepository,
    @Autowired private val proposalRepository: LedgerTemplateProposalRepository,
    @Autowired private val rawMessageRepository: LedgerRawMessageRepository,
    @Autowired private val ledgerCleaner: LedgerCleaner,
) {
    @BeforeEach
    fun categories() {
        categoryRepository.resetTestCategories(100L)
    }

    @BeforeEach
    @AfterEach
    fun clearLedger() = ledgerCleaner.clear()

    @Test
    fun `분류 목록에서 고른 이름으로 결제와 품목의 분류를 바꾸고, 없는 분류는 거절한다`() {
        val merchant = merchantRepository.save(LedgerMerchant(100L, "맥스 스토어", "맥스 스토어"))
        val payment = LedgerTransaction(100L, null, merchant.id, LedgerTransactionSource.MANUAL, ZonedDateTime.now(), BigDecimal("18100"), "KRW", null, 0)
        payment.categorize(Category("문화생활"))
        val saved = transactionRepository.save(payment)
        itemRepository.save(LedgerItem(saved.id, "볼펜 0.7", 2, null, "문화생활", null, null, LedgerItemSource.ANSWER))

        assertThat(categoryTools.categories()).contains("생활용품 > 필기구", "보험").doesNotContain("생활용품")

        val changed = paymentTools.recategorize(saved.id, "생활용품 > 필기구")

        assertThat(changed.category).isEqualTo(Category("생활용품", "필기구"))
        assertThat(itemRepository.findAll().single().category).isEqualTo(Category("생활용품", "필기구"))
        assertThatThrownBy { paymentTools.recategorize(saved.id, "없는 분류") }.isInstanceOf(BotException::class.java).hasMessageContaining("없는 분류")
    }

    @Test
    fun `품목을 통째로 바꾸고, 이름 · 개당 금액이 같은 품목은 한 줄로 합친다`() {
        val saved = payment()
        val pen = ItemInput("볼펜 0.7", null, BigDecimal("2100"), "생활용품 > 필기구", null)
        val discounted = ItemInput("유니볼 원", 1, BigDecimal("750"), "생활용품 > 필기구", null)

        val changed = paymentTools.updateItems(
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
        assertThatThrownBy { paymentTools.updateItems(saved.id, listOf(pen.copy(category = "없는 분류"))) }.hasMessageContaining("없는 분류")
        assertThatThrownBy { paymentTools.updateItems(saved.id, emptyList()) }.isInstanceOf(BotException::class.java)
    }

    @Test
    fun `결제를 취소로 표시하면 질문이 닫히고, 되살린 뒤 다시 물으면 보낼 차례가 된다`() {
        val saved = payment()
        val question = questionRepository.save(LedgerQuestion(100L, saved.id, ZonedDateTime.now()))

        assertThat(paymentTools.cancelTransaction(saved.id).canceledAt).isNotNull()
        assertThat(questionRepository.findById(question.id).orElseThrow().status).isEqualTo(LedgerQuestionStatus.CANCELED)
        assertThatThrownBy { paymentTools.cancelTransaction(saved.id) }.hasMessageContaining("이미 취소된")
        assertThatThrownBy { questionTools.reask(saved.id) }.hasMessageContaining("취소된 결제")

        assertThat(paymentTools.restoreTransaction(saved.id).canceledAt).isNull()
        assertThat(questionTools.reask(saved.id).status).isEqualTo(LedgerQuestionStatus.WAITING)
        assertThatThrownBy { questionTools.reask(saved.id) }.hasMessageContaining("답을 기다리는")
    }

    @Test
    fun `결제를 아예 지우면 결제 · 품목 · 질문이 없어지고, 직접 적은 결제는 되돌릴 원문이 없다`() {
        val saved = payment()
        itemRepository.save(LedgerItem(saved.id, "볼펜", 1, null, "생활용품", "필기구", null, LedgerItemSource.MANUAL))
        questionRepository.save(LedgerQuestion(100L, saved.id, ZonedDateTime.now()))

        val deleted = paymentTools.deleteTransaction(saved.id)

        assertThat(deleted.rawMessageId).isNull()
        assertThat(deleted.payment.payment.merchant).isEqualTo("맥스 스토어")
        assertThat(transactionRepository.findAll()).isEmpty()
        assertThat(itemRepository.findAll()).isEmpty()
        assertThat(questionRepository.findAll()).isEmpty()
        assertThatThrownBy { paymentTools.deleteTransaction(saved.id) }.hasMessageContaining("없는 결제")
        assertThatThrownBy { paymentTools.restoreDeleted(999) }.hasMessageContaining("없는 원문")
    }

    @Test
    fun `요약은 트랜잭션 프록시를 거쳐 불러도 된다 (예전에는 clock 이 null 이라 실패)`() {
        payment()

        assertThat(reportTools.summary().month.amount).isEqualByComparingTo("18100")
    }

    @Test
    fun `질문에 답을 달고, 직접 지출을 품목과 함께 기록한다`() {
        val saved = payment()
        val question = questionRepository.save(LedgerQuestion(100L, saved.id, ZonedDateTime.now()))

        assertThat(questionTools.answerQuestion(question.id, "볼펜 두 자루").status).isEqualTo(LedgerQuestionStatus.ANSWERED)
        assertThat(questionRepository.findById(question.id).orElseThrow().answerText).isEqualTo("볼펜 두 자루")

        val manual = paymentTools.addManual("김밥천국", BigDecimal("9000"), listOf(ItemInput("김치찌개", null, BigDecimal("9000"), "식비 > 외식", null)))
        assertThat(manual.payment.merchant).isEqualTo("김밥천국")
        assertThat(manual.items.single().category).isEqualTo(Category("식비", "외식"))
        assertThatThrownBy { paymentTools.addManual("x", BigDecimal.ZERO, emptyList()) }.hasMessageContaining("금액")
        assertThatThrownBy { paymentTools.addManual("x", BigDecimal.ONE, listOf(ItemInput("y", null, null, "없는 분류", null))) }.hasMessageContaining("없는 분류")
    }

    @Test
    fun `질문이 없던 결제도 다시 물을 수 있다`() {
        val saved = payment()

        assertThat(questionTools.reask(saved.id).status).isEqualTo(LedgerQuestionStatus.WAITING)
        assertThat(questionRepository.findByTransactionId(saved.id)).isNotNull()
    }

    @Test
    fun `분류를 더하고 지우면 품목은 옮기고, 다시 물은 질문은 건너뛸 수 있다`() {
        assertThat(categoryTools.addCategory("취미", "보드게임")).contains("취미", "취미 > 보드게임")
        assertThat(categoryTools.deleteCategory("취미", "보드게임")).isEqualTo("취미")
        assertThat(categoryTools.deleteCategory("취미", null)).isEqualTo("기타")
        assertThatThrownBy { categoryTools.deleteCategory("취미", null) }.isInstanceOf(BotException::class.java)

        val saved = payment()
        val question = questionTools.reask(saved.id)
        assertThat(questionTools.skipQuestion(question.id).status).isEqualTo(LedgerQuestionStatus.SKIPPED)
    }

    @Test
    fun `기간 태그는 그 기간 결제와 새로 기록한 결제에 붙고, 뗀 결제는 합계에서 빠지며, 태그를 지워도 결제는 남는다`() {
        val saved = payment()
        val today = LocalDate.now(clock)

        val tag = tagTools.createTag("#공주여행", today.minusDays(1).toString(), today.plusDays(1).toString())
        assertThat(tag.name).isEqualTo("공주여행")
        assertThat(tag.added).isEqualTo(1)

        val manual = paymentTools.addManual("공산성 매점", BigDecimal("3000"), listOf(ItemInput("생수", null, BigDecimal("3000"), "식비 > 외식", null)))
        assertThat(manual.tags).containsExactly("공주여행")

        val report = tagTools.tagReport("공주여행")
        assertThat(report.total.amount).isEqualByComparingTo("21100")
        assertThat(report.payments.map { it.merchant }).containsExactly("맥스 스토어", "공산성 매점")
        assertThat(report.categories.map { it.major }).containsExactly("미분류", "식비")
        assertThat(paymentTools.transactions(7).map { it.tags }).containsOnly(listOf("공주여행"))

        tagTools.untagTransaction(saved.id, "공주여행")
        assertThat(tagTools.tagReport("공주여행").total.amount).isEqualByComparingTo("3000")
        assertThatThrownBy { tagTools.untagTransaction(saved.id, "공주여행") }.hasMessageContaining("태그가 없다")
        assertThat(tagTools.tagTransaction(saved.id, "출장").added).isEqualTo(1)
        assertThat(tagTools.tags().map { it.name to it.total.amount.toInt() }).containsExactly("출장" to 18100, "공주여행" to 3000)
        assertThatThrownBy { tagTools.createTag("공주 여행", null, null) }.hasMessageContaining("띄어쓰기")

        assertThat(tagTools.deleteTag("공주여행")).isEqualTo(1)
        paymentTools.deleteTransaction(saved.id)
        assertThat(tagTools.tags().single().total.count).isZero()
        assertThat(transactionTagRepository.findAll()).isEmpty()
        assertThat(transactionRepository.findAll().map { it.amount.toInt() }).containsExactly(3000)
    }

    @Test
    fun `가게 · 결제수단을 고치면 그 이름의 가게로 옮기고, 그 가게가 기억한 분류가 들어간다`() {
        val saved = payment()
        val station = merchantRepository.save(LedgerMerchant(100L, "풍덕천주유소", "풍덕천주유소").apply { remember(Category("교통/차량", "주유")) })

        val changed = paymentTools.editPayment(saved.id, " 풍덕천주유소 ", "현금")

        assertThat(changed.payment.merchant).isEqualTo("풍덕천주유소")
        assertThat(changed.payment.paymentMethod).isEqualTo("현금")
        assertThat(changed.category).isEqualTo(Category("교통/차량", "주유"))
        assertThat(transactionRepository.findById(saved.id).orElseThrow().merchantId).isEqualTo(station.id)

        assertThat(paymentTools.editPayment(saved.id, null, "").payment.paymentMethod).isNull()
        assertThat(paymentTools.editPayment(saved.id, "손세차장", null).payment.merchant).isEqualTo("손세차장")
        assertThat(merchantRepository.findAll().map { it.rawName }).contains("손세차장")
        assertThatThrownBy { paymentTools.editPayment(saved.id, null, null) }.isInstanceOf(BotException::class.java).hasMessageContaining("바꿀 가게나 결제수단")
        assertThatThrownBy { paymentTools.editPayment(saved.id, null, "가".repeat(33)) }.isInstanceOf(BotException::class.java).hasMessageContaining("32자")
    }

    @Test
    fun `가게를 고쳐도 결제에 있던 분류는 그대로고, 함께 준 결제수단이 틀리면 가게도 바뀌지 않는다`() {
        val saved = payment()
        paymentTools.recategorize(saved.id, "보험")
        merchantRepository.save(LedgerMerchant(100L, "풍덕천주유소", "풍덕천주유소").apply { remember(Category("교통/차량", "주유")) })

        assertThatThrownBy { paymentTools.editPayment(saved.id, "풍덕천주유소", "가".repeat(33)) }.hasMessageContaining("32자")
        assertThat(transactionRepository.findById(saved.id).orElseThrow().merchantId).isEqualTo(saved.merchantId)
        assertThatThrownBy { paymentTools.editPayment(saved.id, "  ", null) }.hasMessageContaining("가게 이름이 비었다옹")

        assertThat(paymentTools.editPayment(saved.id, "풍덕천주유소", null).category).isEqualTo(Category("보험"))
    }

    @Test
    fun `가게 이름 없이 직접 기록하면 수동 입력으로 남고, 취소하지 않은 결제는 되살리지 못한다`() {
        val manual = paymentTools.addManual(" ", BigDecimal("9000"), listOf(ItemInput("김치찌개", null, BigDecimal("9000"), "식비 > 외식", null)))

        assertThat(manual.payment.merchant).isEqualTo("수동 입력")
        assertThat(manual.payment.paymentMethod).isNull()
        assertThat(transactionRepository.findById(manual.transactionId).orElseThrow().source).isEqualTo(LedgerTransactionSource.MANUAL)
        assertThatThrownBy { paymentTools.restoreTransaction(manual.transactionId) }.hasMessageContaining("취소되지 않은 결제")
    }

    @Test
    fun `새 형식 초안을 승인하면 approved 만, 거절하면 rejected 만 돌려준다`() {
        val approved = templateTools.answerTemplate(proposal("새카드 {amount}원 {merchant}", "새카드 100원 가게").id, true)
        assertThat(approved.approved?.template?.pattern).isEqualTo("새카드 {amount}원 {merchant}")
        assertThat(approved.rejected).isNull()

        val waiting = proposal("헌카드 {amount}원 {merchant}", "헌카드 100원 가게")
        assertThat(templateTools.templates().openProposals.map { it.id }).containsExactly(waiting.id)
        val rejected = templateTools.answerTemplate(waiting.id, false)
        assertThat(rejected.approved).isNull()
        assertThat(rejected.rejected?.status).isEqualTo(LedgerTemplateProposalStatus.REJECTED)

        approved.approved?.template?.let { templateTools.deleteTemplate(it.id) }
    }

    @Test
    fun `한 달 결산은 달이 없으면 이번 달, 있으면 그 달을 본다`() {
        assertThat(reportTools.monthReport(null).month).isEqualTo(YearMonth.now(clock))
        assertThat(reportTools.monthReport("2026-11").month).isEqualTo(YearMonth.of(2026, 11))
        assertThatThrownBy { reportTools.monthReport("11월") }.isInstanceOf(DateTimeParseException::class.java)
    }

    private fun proposal(pattern: String, body: String): LedgerTemplateProposal {
        val raw = rawMessageRepository.save(LedgerRawMessage(100L, LedgerRawSource.entries.first(), null, body, body.sha256(), ZonedDateTime.now(clock)))
        return proposalRepository.save(LedgerTemplateProposal(100L, raw.id, "새 형식", pattern, null, true))
    }

    private fun payment(): LedgerTransaction {
        val merchant = merchantRepository.save(LedgerMerchant(100L, "맥스 스토어", "맥스 스토어"))
        return transactionRepository.save(LedgerTransaction(100L, null, merchant.id, LedgerTransactionSource.MANUAL, ZonedDateTime.now(), BigDecimal("18100"), "KRW", null, 0))
    }
}
