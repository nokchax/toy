package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.reply
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.ledger.LedgerCategoryRepository
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.ledger.LedgerCleaner
import com.nokchax.toy.common.ledger.category.resetTestCategories
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean

/** 결제를 고치고, 취소하고, 다시 묻고, 목록으로 보는 명령 */
@SpringBootTest
@ActiveProfiles("test")
class LedgerPaymentCommandTest(
    @Autowired private val dispatcher: CommandDispatcher,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val categoryRepository: LedgerCategoryRepository,
    @Autowired private val ledgerCleaner: LedgerCleaner,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    private val chatId = 100L

    @BeforeEach
    fun setUp() {
        ledgerCleaner.clear()
        categoryRepository.resetTestCategories(chatId)
    }

    private fun send(text: String) = dispatcher.reply(chatId, text)

    private fun payment() = transactionRepository.saveKimbapPayment(chatId, merchantRepository)

    @Test
    fun `취소로 표시하고 되돌리고, 다시 물으면 질문 목록에 나온다`() {
        val id = payment()

        val canceled = send("/lg cancel $id")
        assertThat(canceled.text).contains("김밥천국", "취소로 표시했다옹")
        assertThat(canceled.buttons.flatten().map { it.callback }).containsExactly("/lg uncancel $id")
        assertThat(transactionRepository.findById(id).orElseThrow().canceledAt).isNotNull()

        assertThat(send("/lg uncancel $id").text).contains("취소를 되돌렸다옹")
        assertThat(transactionRepository.findById(id).orElseThrow().canceledAt).isNull()

        assertThat(send("/lg reask $id").text).contains("김밥천국 9,000원 다시 묻는다옹")
        assertThat(send("/lg q").text).contains("❓ 질문 최근 1건", "김밥천국 9,000원 · WAITING")
        assertThat(send("/lg q answered").text).contains("(ANSWERED) 최근 0건", "없다옹")
        assertThat(send("/lg q 모름").text).startsWith("/ledger q [")
    }

    @Test
    fun `결제의 가게 · 결제수단을 고치고, 결제수단 - 는 지운다`() {
        val id = payment()

        val shop = send("/lg edit $id 가게 풍덕천 주유소")
        assertThat(shop.text).contains("풍덕천 주유소 9,000원", "✏️ 가게를 고쳤다옹: 풍덕천 주유소")
        assertThat(send("/lg edit $id 수단 현금").text).contains("✏️ 결제수단을 고쳤다옹: 현금")
        assertThat(transactionRepository.findById(id).orElseThrow().paymentMethod).isEqualTo("현금")
        assertThat(send("/lg e $id pay -").text).contains("결제수단을 지웠다옹")
        assertThat(transactionRepository.findById(id).orElseThrow().paymentMethod).isNull()
        assertThat(send("/lg edit $id 메모 세차").text).startsWith("/ledger edit <결제 id>")
        assertThat(send("/lg edit $id 가게").text).startsWith("/ledger edit <결제 id>")
    }

    @Test
    fun `결제 목록은 일수가 없으면 이번 달, 일수를 주면 최근 며칠이다`() {
        assertThat(send("/lg list").text).matches("🧾 \\d{1,2}월 결제가 없다옹")

        payment()

        assertThat(send("/lg list").text).containsPattern("^🧾 \\d{1,2}월 결제 1건 · 합계 9,000원")
        assertThat(send("/lg ls 0").text).startsWith("🧾 최근 0일 결제 1건 · 합계 9,000원")
    }
}
