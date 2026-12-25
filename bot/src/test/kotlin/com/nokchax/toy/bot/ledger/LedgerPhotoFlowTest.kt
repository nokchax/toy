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
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.item.NewItem
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyList
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.math.BigDecimal

/** 사진으로 질문에 답하거나 직접 기록한다 */
@SpringBootTest
@ActiveProfiles("test")
class LedgerPhotoFlowTest(
    @Autowired private val ingestService: LedgerIngestService,
    @Autowired private val questionDispatcher: LedgerQuestionDispatcher,
    @Autowired private val answerHandler: LedgerAnswerHandler,
    @Autowired private val interpretJob: LedgerInterpretJob,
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
    private val jpeg = byteArrayOf(1, 2, 3)

    private fun anyImage() = interpreter.interpretImage(anyPaymentInfo(), any(ByteArray::class.java) ?: jpeg, any(), anyList())

    private fun anyManualImage() = interpreter.interpretManualImage(any(ByteArray::class.java) ?: jpeg, any(), anyList())

    @BeforeEach
    fun setUp() {
        ledgerCleaner.clear()
        categoryRepository.resetTestCategories(chatId)
        interpretJob.resume()
        `when`(interpreter.enabled).thenReturn(true)
        sender.stubSend()
    }

    @Test
    fun `질문에 사진으로 답하면 바로 품목을 읽어 답과 함께 저장한다`() {
        `when`(anyImage()).thenReturn(listOf(chicken, coke))
        ingestService.payCoupangEats(chatId)
        questionDispatcher.sendDue()

        val outcome = answerHandler.handlePhoto(chatId, null, "콜라는 동료꺼") { jpeg }

        assertThat(outcome.reply).contains("품목 2개를 읽었다옹")
        assertThat(outcome.answeredText).contains("✅ 쿠팡이츠 21,000원", "→ 치킨 18,000원 (식비 > 배달)")
        assertThat(outcome.answeredButtons.flatten().map { it.text }).containsExactly("🏷 분류 바꾸기", "🗑 삭제")
        val question = questionRepository.findAll().single()
        assertThat(question.answerText).isEqualTo("콜라는 동료꺼 · 📷 치킨, 콜라")
        assertThat(question.interpretedAt).isNotNull()
        assertThat(transactionRepository.findAll().single().category).isEqualTo(Category("식비", "배달"))

        assertThat(interpretJob.interpretPending()).isZero()
    }

    @Test
    fun `질문이 없을 때 보낸 영수증 사진은 수동 결제로, 읽지 못하면 안내만`() {
        `when`(anyManualImage())
            .thenReturn(ManualExpense("김밥천국", BigDecimal("12000"), listOf(NewItem("참치김밥", 2, BigDecimal("12000"), Category("식비", "외식"), null))))
            .thenReturn(null)

        val outcome = answerHandler.handlePhoto(chatId, null, null) { jpeg }
        assertThat(outcome.reply).contains("사진으로 직접 기록했다옹", "김밥천국 12,000원", "→ 참치김밥 ×2 12,000원 (식비 > 외식)")
        assertThat(transactionRepository.findAll().single().source).isEqualTo(LedgerTransactionSource.MANUAL)

        assertThat(answerHandler.handlePhoto(chatId, null, null) { jpeg }.reply).contains("읽지 못했다옹")
        assertThat(transactionRepository.count()).isEqualTo(1)
    }

    @Test
    fun `질문이 아닌 메시지에 답장한 사진은 최근 질문의 답으로 기록하지 않고, 질문에 답장한 사진은 기록한다`() {
        `when`(anyImage()).thenReturn(listOf(chicken, coke))
        `when`(anyManualImage()).thenReturn(null)
        ingestService.payCoupangEats(chatId)
        questionDispatcher.sendDue()
        val question = questionRepository.findAll().single()

        val outcome = answerHandler.handlePhoto(chatId, question.telegramMessageId!! + 1, null) { jpeg }

        assertThat(outcome.answered).isNull()
        assertThat(outcome.reply).contains("답장한 메시지는 질문이 아니라서 답으로 기록하지 않았고", "읽지 못했다옹")
        assertThat(questionRepository.findAll().single().open).isTrue()

        assertThat(answerHandler.handlePhoto(chatId, question.telegramMessageId, null) { jpeg }.answered!!.id).isEqualTo(question.id)
    }

    @Test
    fun `사진을 읽지 못하면 질문은 그대로 두고, 키가 없으면 사진을 받지도 않는다`() {
        `when`(anyImage()).thenThrow(InterpretException("Claude 가 답을 거절함", retryable = false))
        ingestService.payCoupangEats(chatId)
        questionDispatcher.sendDue()

        assertThat(answerHandler.handlePhoto(chatId, null, null) { jpeg }.reply).contains("사진을 읽지 못했다옹", "글로 답해줘라옹")
        assertThat(questionRepository.findAll().single().open).isTrue()

        `when`(interpreter.enabled).thenReturn(false)
        var downloaded = false
        assertThat(
            answerHandler.handlePhoto(chatId, null, null) {
                downloaded = true
                jpeg
            }.reply,
        ).contains("API 키가 필요하다옹")
        assertThat(downloaded).isFalse()
    }
}
