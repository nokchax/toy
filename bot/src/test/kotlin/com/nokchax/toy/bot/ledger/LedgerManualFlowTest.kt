package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.bot.telegram.stubSend
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerCategoryRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.ledger.LedgerCleaner
import com.nokchax.toy.common.ledger.category.resetTestCategories
import com.nokchax.toy.common.ledger.item.NewItem
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.math.BigDecimal

/** 질문이 없을 때 보낸 글을 직접 기록한다 */
@SpringBootTest
@ActiveProfiles("test")
class LedgerManualFlowTest(
    @Autowired private val answerHandler: LedgerAnswerHandler,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val categoryRepository: LedgerCategoryRepository,
    @Autowired private val ledgerCleaner: LedgerCleaner,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    @MockitoBean
    private lateinit var interpreter: AnswerInterpreter

    private val chatId = 100L

    /** Kotlin 의 non-null 인자라 eq() 가 돌려주는 null 대신 같은 값을 넘긴다 */
    private fun anyManual(text: String) = interpreter.interpretManual(eq(text) ?: text, anyList())

    @BeforeEach
    fun setUp() {
        ledgerCleaner.clear()
        categoryRepository.resetTestCategories(chatId)
        `when`(interpreter.enabled).thenReturn(true)
        sender.stubSend()
    }

    @Test
    fun `질문이 없을 때 보낸 지출은 수동 결제로 기록한다`() {
        `when`(anyManual("점심 김치찌개 9000원"))
            .thenReturn(ManualExpense("김치찌개집", BigDecimal("9000"), listOf(NewItem("김치찌개", 1, BigDecimal("9000"), Category("식비", "외식"), null))))

        val outcome = answerHandler.handle(chatId, null, "점심 김치찌개 9000원")

        assertThat(outcome.reply).contains("직접 기록했다옹", "김치찌개집 9,000원", "→ 김치찌개 9,000원 (식비 > 외식)")
        val transaction = transactionRepository.findAll().single()
        assertThat(transaction.source).isEqualTo(LedgerTransactionSource.MANUAL)
        assertThat(transaction.category).isEqualTo(Category("식비", "외식"))
        assertThat(questionRepository.count()).isZero()
    }

    @Test
    fun `지출이 아닌 글은 안내만 한다`() {
        `when`(anyManual("안녕")).thenReturn(null)

        assertThat(answerHandler.handle(chatId, null, "안녕").reply).contains("답을 기다리는 결제가 없다옹")
        assertThat(transactionRepository.count()).isZero()
    }
}
