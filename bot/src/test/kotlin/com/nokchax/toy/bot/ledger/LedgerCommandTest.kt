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

/** /lg 의 요약과 틀린 인자에 대한 사용법 */
@SpringBootTest
@ActiveProfiles("test")
class LedgerCommandTest(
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
    fun `직접 기록은 키가 없으면 이유를 말한다`() {
        assertThat(send("/lg add 점심 김치찌개 9000원").text).contains("Anthropic API 키가 필요하다옹")
        assertThat(send("/lg add").text).startsWith("/ledger add <글>")
    }

    @Test
    fun `틀린 인자에는 그 명령의 사용법을 말한다`() {
        val id = payment()
        val usages = listOf(
            "/lg cat 모름" to "/ledger cat add <대분류> [소분류]\n/ledger cat del <대분류> [소분류]",
            "/lg cat add" to "/ledger cat add <대분류> [소분류]\n/ledger cat del <대분류> [소분류]",
            "/lg month 어제" to "/ledger month [last|2026-11|11]",
            "/lg list abc" to "/ledger list [일수]",
            "/lg list -5" to "/ledger list [일수]",
            "/lg pick 1 둘" to "/ledger pick <질문 id> <번호>",
            "/lg skip" to "/ledger skip <질문 id>",
            "/lg never" to "/ledger never <질문 id>",
            "/lg recat $id 하나" to "/ledger recat <결제 id> [대분류 번호]",
            "/lg setcat $id" to "/ledger setcat <결제 id> <번호>",
            "/lg items" to "/ledger items <결제 id>",
            "/lg del 모름" to "/ledger del <결제 id>",
            "/lg delok" to "/ledger delok <결제 id>",
            "/lg undel" to "/ledger undel <원문 id>",
            "/lg cancel" to "/ledger cancel <결제 id>",
            "/lg uncancel" to "/ledger uncancel <결제 id>",
            "/lg reask" to "/ledger reask <결제 id>",
            "/lg raw 모름" to "/ledger raw [FAILED|IGNORED|PARSED|PENDING|DISMISSED]",
            "/lg tag add $id" to "/ledger tag add <결제 id> <태그>\n/ledger tag rm <결제 id> <태그>",
            "/lg tag rm" to "/ledger tag add <결제 id> <태그>\n/ledger tag rm <결제 id> <태그>",
            "/lg tag del" to "/ledger tag del <태그>",
            "/lg tpl 모름" to "/ledger tpl [del <템플릿 id>]",
            "/lg tplok" to "/ledger tplok <초안 id>",
            "/lg tplno" to "/ledger tplno <초안 id>",
            "/lg agentok" to "/ledger agentok <확인 id>",
            "/lg agentno" to "/ledger agentno <확인 id>",
        )

        assertThat(usages.map { (command, _) -> command to send(command).text }).isEqualTo(usages)
    }

    @Test
    fun `하위 명령이 없으면 합계와 답할 결제를, sum · month 는 요약과 결산을 보인다`() {
        payment()

        assertThat(send("/lg").text).startsWith("📊 오늘 9,000원").contains("답을 기다리는 질문이 없다옹")
        assertThat(send("/lg 모르는거").text).startsWith("📊 오늘 9,000원")
        assertThat(send("/lg s").text).startsWith("📊 가계부 요약\n오늘 9,000원 (1건)")
        assertThat(send("/lg m").text).contains("결산\n합계 9,000원 (1건)")
    }

    @Test
    fun `결제 목록은 일수가 없으면 이번 달, 일수를 주면 최근 며칠이다`() {
        assertThat(send("/lg list").text).matches("🧾 \\d{1,2}월 결제가 없다옹")

        payment()

        assertThat(send("/lg list").text).containsPattern("^🧾 \\d{1,2}월 결제 1건 · 합계 9,000원")
        assertThat(send("/lg ls 0").text).startsWith("🧾 최근 0일 결제 1건 · 합계 9,000원")
    }
}
