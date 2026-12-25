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

/** 태그를 붙이고 떼고 보는 명령 */
@SpringBootTest
@ActiveProfiles("test")
class LedgerTagCommandTest(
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
    fun `태그는 기간으로 붙이고, 보고서 · 목록 · 결제 목록에 보이고, 떼고 지워도 결제는 남는다`() {
        val id = payment()

        assertThat(send("/lg tag 공주여행 오늘").text).contains("🔖 공주여행", "이미 있던 결제 1건에 붙였고")
        assertThat(send("/lg tag 공주여행").text).contains("합계 9,000원 (1건)", "#$id", "김밥천국 9,000원")
        assertThat(send("/lg list").text).contains("김밥천국 9,000원 🔖공주여행")
        assertThat(send("/lg tag").text).contains("🔖 태그 1개", "공주여행 (", "9,000원 (1건)")
        assertThat(send("/lg tag rm $id 공주여행").text).contains("뗐다옹", "붙은 결제 0건")
        assertThat(send("/lg tag add $id #공주여행").text).contains("붙였다옹", "붙은 결제 1건")
        assertThat(send("/lg tag del 공주여행").text).contains("결제 1건은 그대로")
        assertThat(transactionRepository.findAll()).hasSize(1)
        assertThat(send("/lg tag 공주여행").text).contains("없는 태그")
        assertThat(send("/lg tag 공주여행 어느날").text).startsWith("/ledger tag <태그> <기간>")
    }

    @Test
    fun `이미 붙은 태그를 다시 붙이면 그렇다고 말한다`() {
        val id = payment()
        send("/lg tag 공주여행 오늘")

        assertThat(send("/lg tag add $id 공주여행").text).contains("이미 붙어 있다옹")
    }
}
