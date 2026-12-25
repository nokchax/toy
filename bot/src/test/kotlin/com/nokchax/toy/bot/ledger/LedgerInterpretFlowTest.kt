package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.reply
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.bot.telegram.stubSend
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerCategoryRepository
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.ledger.LedgerCleaner
import com.nokchax.toy.common.ledger.category.resetTestCategories
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.item.NewItem
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.contains
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean

/** 질문에 글로 한 답을 품목으로 바꾼다 */
@SpringBootTest
@ActiveProfiles("test")
class LedgerInterpretFlowTest(
    @Autowired private val ingestService: LedgerIngestService,
    @Autowired private val questionDispatcher: LedgerQuestionDispatcher,
    @Autowired private val answerHandler: LedgerAnswerHandler,
    @Autowired private val interpretJob: LedgerInterpretJob,
    @Autowired private val commandDispatcher: CommandDispatcher,
    @Autowired private val questionRepository: LedgerQuestionRepository,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val itemRepository: LedgerItemRepository,
    @Autowired private val categoryRepository: LedgerCategoryRepository,
    @Autowired private val ledgerCleaner: LedgerCleaner,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    @MockitoBean
    private lateinit var interpreter: AnswerInterpreter

    private val chatId = 100L
    private val edits = mutableListOf<String>()

    private fun anyInterpret() = interpreter.interpret(anyPaymentInfo(), anyString(), anyList())

    @BeforeEach
    fun setUp() {
        ledgerCleaner.clear()
        categoryRepository.resetTestCategories(chatId)
        interpretJob.resume()
        `when`(interpreter.enabled).thenReturn(true)
        sender.stubSend()
        doAnswer { edits.add(it.getArgument(2)) }.`when`(sender).edit(anyLong(), anyInt(), anyString(), anyList())
    }

    private fun answered(answer: String) {
        ingestService.payCoupangEats(chatId)
        questionDispatcher.sendDue()
        answerHandler.handle(chatId, null, answer)
    }

    private fun command(text: String) = commandDispatcher.reply(chatId, text)

    @Test
    fun `답을 품목으로 바꾸고, 금액이 가장 큰 품목의 분류를 대표 분류로 하고, 질문 메시지를 바꾼다`() {
        `when`(anyInterpret()).thenReturn(listOf(coke, chicken))
        answered("치킨이랑 콜라 두 개, 콜라는 동료꺼")

        assertThat(interpretJob.interpretPending()).isEqualTo(1)

        val transaction = transactionRepository.findAll().single()
        assertThat(transaction.category).isEqualTo(Category("식비", "배달"))
        assertThat(itemRepository.findAll().map { it.name }).containsExactly("콜라", "치킨")
        assertThat(questionRepository.findAll().single().interpretedAt).isNotNull()
        assertThat(edits.last()).contains("✅ 쿠팡이츠 21,000원", "→ 치킨 18,000원 (식비 > 배달)", "→ 콜라 ×2 3,000원 (식비 > 간식/카페) · 동료 것")

        assertThat(interpretJob.interpretPending()).isZero()
        assertThat(command("/lg list 3650").text).contains("쿠팡이츠 21,000원 → 콜라, 치킨 (식비 > 배달)", "식비 21,000원 (배달 21,000원)")
    }

    @Test
    fun `LLM 이 목록에 없는 분류를 내면 소분류 → 대분류 → 기타 순서로 맞춘다`() {
        `when`(anyInterpret()).thenReturn(
            listOf(
                NewItem("야식", 1, null, Category("식비", "야식"), null),
                NewItem("모르는 것", 1, null, Category("없는 분류"), null),
            ),
        )
        answered("야식이랑 뭔가")

        interpretJob.interpretPending()

        assertThat(itemRepository.findAll().map { it.category }).containsExactly(Category("식비"), Category("기타"))
    }

    @Test
    fun `잠깐 실패하면 다음에 다시, 다시 해도 안 되는 실패는 포기하고 답 원문은 남긴다`() {
        `when`(anyInterpret())
            .thenThrow(InterpretException("요청 한도 초과", retryable = true))
            .thenThrow(InterpretException("요청 오류 (400)", retryable = false))
        answered("치킨")

        assertThat(interpretJob.interpretPending()).isZero()
        assertThat(questionRepository.findAll().single().interpretAttempts).isEqualTo(1)

        assertThat(interpretJob.interpretPending()).isZero()
        val question = questionRepository.findAll().single()
        assertThat(question.interpretError).contains("400")
        assertThat(question.answerText).isEqualTo("치킨")

        assertThat(interpretJob.interpretPending()).isZero()
        assertThat(itemRepository.count()).isZero()
    }

    @Test
    fun `키 · 권한 오류는 답을 포기하지 않고 쉬었다가, 고치면 이어서 한다`() {
        `when`(anyInterpret())
            .thenThrow(InterpretException("API 키 오류 (401)", retryable = true, configError = true))
            .thenReturn(listOf(chicken))
        answered("치킨")

        assertThat(interpretJob.interpretPending()).isZero()
        val question = questionRepository.findAll().single()
        assertThat(question.interpretAttempts).isZero()
        verify(sender).send(eq(chatId), contains("API 키 오류") ?: "", anyList(), anyBoolean())

        assertThat(interpretJob.interpretPending()).isZero()
        verify(interpreter, times(1)).interpret(anyPaymentInfo(), anyString(), anyList())

        interpretJob.resume()
        assertThat(interpretJob.interpretPending()).isEqualTo(1)
        assertThat(itemRepository.findAll().single().name).isEqualTo("치킨")
    }

    @Test
    fun `키가 없으면 해석하지 않고 답만 남긴다`() {
        `when`(interpreter.enabled).thenReturn(false)
        answered("치킨")

        assertThat(interpretJob.interpretPending()).isZero()
        assertThat(questionRepository.findAll().single().answerText).isEqualTo("치킨")
    }
}
