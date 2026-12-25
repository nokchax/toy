package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.reply
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.ledger.LedgerCategoryRepository
import com.nokchax.toy.common.ledger.LedgerCleaner
import com.nokchax.toy.common.ledger.category.resetTestCategories
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean

/** 출금을 결제로 넣을 상대를 정하는 명령 */
@SpringBootTest
@ActiveProfiles("test")
class LedgerWithdrawalCommandTest(
    @Autowired private val dispatcher: CommandDispatcher,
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

    @Test
    fun `출금을 결제로 넣을 상대를 정하고 보고 뺀다`() {
        assertThat(send("/lg wd").text).contains("출금을 결제로 넣는 상대가 없다옹")

        assertThat(send("/lg wd add 홍길동 주거/통신 > 월세 -name 월세").text).contains("홍길동 로 나가는 돈을 월세 (주거/통신 > 월세) 로 넣는다옹")
        assertThat(send("/lg wd").text).contains("· 홍길동 → 월세 (주거/통신 > 월세)")
        assertThat(send("/lg wd add 김철수 없는분류").text).doesNotContain("넣는다옹")

        assertThat(send("/lg wd rm 홍길동").text).contains("이제 결제로 넣지 않는다옹")
        assertThat(send("/lg wd rm 홍길동").text).contains("출금을 기록하는 상대가 아니다옹")
        assertThat(send("/lg wd 모름").text).startsWith("/ledger wd")
    }
}
