package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.ledger.item.ItemView
import com.nokchax.toy.common.ledger.query.TransactionView
import com.nokchax.toy.common.ledger.question.QuestionView
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.ZonedDateTime

class LedgerFormatsTest {
    private val paidAt = ZonedDateTime.parse("2026-12-03T12:30:00+09:00")
    private val delivery = Category("식비", "배달")

    private fun payment(
        id: Long,
        amount: String,
        merchant: String? = "가게$id",
        currency: String = "KRW",
        amountKrw: String? = amount.takeIf { currency == "KRW" },
        category: Category? = null,
        items: List<ItemView> = emptyList(),
        questionStatus: LedgerQuestionStatus? = null,
        answer: String? = null,
        canceled: Boolean = false,
        tags: List<String> = emptyList(),
    ) = TransactionView(
        id = id,
        paidAt = paidAt,
        amount = BigDecimal(amount),
        currency = currency,
        amountKrw = amountKrw?.let { BigDecimal(it) },
        fxRate = null,
        merchant = merchant,
        paymentMethod = null,
        installmentMonths = 0,
        canceledAt = paidAt.takeIf { canceled },
        rawMessageId = null,
        questionStatus = questionStatus,
        answer = answer,
        source = LedgerTransactionSource.MANUAL,
        category = category,
        items = items,
        tags = tags,
    )

    private fun question(status: LedgerQuestionStatus) = QuestionView(7, 3, 100, null, status, "김밥천국", BigDecimal("9000"), "KRW", paidAt, "현금", listOf("김밥"), "참치김밥")

    @Test
    fun `결제 목록은 합계 · 분류별 합계와 결제마다 품목 · 답 · 상태를 보여 준다`() {
        val list = listOf(
            payment(1, "21000", category = delivery, items = listOf(ItemView("치킨", 1, null, delivery, null), ItemView("콜라", 1, null, delivery, null)), questionStatus = LedgerQuestionStatus.ANSWERED),
            payment(2, "9000", category = Category("식비", "외식"), questionStatus = LedgerQuestionStatus.ANSWERED, answer = "김밥"),
            payment(3, "5000", category = Category("보험"), tags = listOf("여행")),
            payment(4, "1000", merchant = null, questionStatus = LedgerQuestionStatus.ASKED),
            payment(5, "7000", canceled = true),
            payment(6, "10", currency = "USD", amountKrw = "14000"),
            payment(7, "5.5", currency = "USD"),
        )

        assertThat(LedgerListFormats.transactions("12월", list)).isEqualTo(
            """
            🧾 12월 결제 6건 · 합계 50,000원 (외화 환산 포함) + 5.5 USD (환산 전)
            식비 30,000원 (배달 21,000원, 외식 9,000원) · 미분류 15,000원 · 보험 5,000원

            12-03 12:30 가게1 21,000원 → 치킨, 콜라 (식비 > 배달)
            12-03 12:30 가게2 9,000원 → 김밥
            12-03 12:30 가게3 5,000원 🔖여행
            12-03 12:30 (가맹점 모름) 1,000원 → ❔
            12-03 12:30 가게5 7,000원 (취소)
            12-03 12:30 가게6 10 USD (≈14,000원)
            12-03 12:30 가게7 5.5 USD
            """.trimIndent(),
        )
        assertThat(LedgerListFormats.transactions("12월", emptyList())).isEqualTo("🧾 12월 결제가 없다옹")
    }

    @Test
    fun `결제가 많으면 40건까지만 보여 주고 나머지 수를 적는다`() {
        val text = LedgerListFormats.transactions("최근 7일", (1L..42L).map { payment(it, "1000") })

        assertThat(text.lines()).hasSize(2 + 40 + 1)
        assertThat(text).startsWith("🧾 최근 7일 결제 42건 · 합계 42,000원\n\n").endsWith("가게40 1,000원\n… 외 2건")
    }

    @Test
    fun `질문은 상태에 따라 다르게 보이고, 답했거나 건너뛴 것만 버튼이 남는다`() {
        val asking = "💳 김밥천국 9,000원\n12-03 12:30 · 현금\n\n뭘 샀는지 이 메시지에 답장해줘라옹 (예: 아아랑 샌드위치, 아아는 동료꺼)"
        assertThat(LedgerQuestionStatus.entries.associateWith { LedgerFormats.closed(question(it)) }).isEqualTo(
            mapOf(
                LedgerQuestionStatus.WAITING to asking,
                LedgerQuestionStatus.ASKED to asking,
                LedgerQuestionStatus.ANSWERED to "✅ 김밥천국 9,000원\n→ 참치김밥",
                LedgerQuestionStatus.SKIPPED to "⏭ 김밥천국 9,000원 (건너뜀)",
                LedgerQuestionStatus.CANCELED to "↩️ 김밥천국 9,000원 (결제 취소)",
            ),
        )
        assertThat(LedgerQuestionStatus.entries.filter { LedgerFormats.closedButtons(question(it)).isNotEmpty() }).containsExactly(LedgerQuestionStatus.ANSWERED, LedgerQuestionStatus.SKIPPED)
    }
}
