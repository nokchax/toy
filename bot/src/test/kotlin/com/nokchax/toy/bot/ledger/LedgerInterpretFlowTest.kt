package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerCategoryRepository
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import com.nokchax.toy.common.ledger.category.resetTestCategories
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.item.NewItem
import com.nokchax.toy.common.ledger.item.PaymentInfo
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.contains
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.reset
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.math.BigDecimal

/** 답 → (LLM) 품목 · 대표 분류 → 질문 메시지 갱신, 실패 재시도, 수동 입력. LLM 은 가짜 */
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
    @Autowired private val merchantRepository: LedgerMerchantRepository,
    @Autowired private val rawMessageRepository: LedgerRawMessageRepository,
    @Autowired private val itemRepository: LedgerItemRepository,
    @Autowired private val categoryRepository: LedgerCategoryRepository,
    @Autowired private val categoryService: LedgerCategoryService,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    @MockitoBean
    private lateinit var interpreter: AnswerInterpreter

    private val chatId = 100L
    private var nextMessageId = 900
    private val edits = mutableListOf<String>()

    private val chicken = NewItem("치킨", 1, BigDecimal("18000"), Category("식비", "배달"), null)
    private val coke = NewItem("콜라", 2, BigDecimal("3000"), Category("식비", "간식/카페"), "동료 것")

    /** interpret(payment, answer, categories) 를 어떤 인자로 부르든 */
    private fun anyInterpret() = interpreter.interpret(any(PaymentInfo::class.java) ?: payment(), anyString(), anyList())

    /** interpretManual(text, categories). Kotlin 의 non-null 인자라 eq() 가 돌려주는 null 대신 같은 값을 넘긴다 */
    private fun anyManual(text: String) = interpreter.interpretManual(eq(text) ?: text, anyList())

    @BeforeEach
    fun setUp() {
        itemRepository.deleteAll()
        questionRepository.deleteAll()
        transactionRepository.deleteAll()
        merchantRepository.deleteAll()
        rawMessageRepository.deleteAll()
        categoryRepository.resetTestCategories(chatId)
        reset(sender, interpreter)
        interpretJob.resume()
        edits.clear()
        `when`(sender.enabled).thenReturn(true)
        `when`(interpreter.enabled).thenReturn(true)
        doAnswer { nextMessageId++ }.`when`(sender).send(anyLong(), anyString(), anyList(), anyBoolean())
        doAnswer { edits.add(it.getArgument(2)) }.`when`(sender).edit(anyLong(), anyInt(), anyString(), anyList())
    }

    /** 결제 → 질문 발송 → 답 */
    private fun answered(answer: String) {
        ingestService.ingestNotification(chatId, "card", "하나0*3*체크승인 김*현 21,000원11/29 17:13 쿠팡이츠")
        questionDispatcher.sendDue()
        answerHandler.handle(chatId, null, answer)
    }

    private fun command(text: String) = commandDispatcher.dispatch(BotRequest.parse(text, chatId)!!) as TextResponse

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

        // 이미 바꾼 답은 다시 하지 않는다
        assertThat(interpretJob.interpretPending()).isZero()
        assertThat(command("/lg list 30").text).contains("쿠팡이츠 21,000원 → 콜라, 치킨 (식비 > 배달)", "식비 21,000원 (배달 21,000원)")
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
    fun `분류를 추가하면 LLM 목록에 들어가고, 지우면 그 분류 품목을 옮긴다`() {
        assertThat(command("/lg cat").text).contains("식비 > 외식 · 배달 · 데이트 · 식재료 · 간식/카페 · 술/회식 · 기타", "교통/차량 > 대중교통", "보험")

        assertThat(command("/lg cat add 식비 야식").text).contains("식비 > 야식 추가했다옹")
        assertThat(categoryService.choices(chatId)).contains(Category("식비", "야식")).doesNotContain(Category("식비"))

        `when`(anyInterpret()).thenReturn(listOf(NewItem("떡볶이", 1, null, Category("식비", "야식"), null)))
        answered("떡볶이")
        interpretJob.interpretPending()
        assertThat(itemRepository.findAll().single().category).isEqualTo(Category("식비", "야식"))

        assertThat(command("/lg cat del 식비 야식").text).contains("식비 > 기타 로 옮겼다옹")
        assertThat(itemRepository.findAll().single().category).isEqualTo(Category("식비", "기타"))
        assertThat(transactionRepository.findAll().single().category).isEqualTo(Category("식비", "기타"))

        assertThat(command("/lg cat del 기타").text).contains("지울 수 없다옹")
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

        // 포기한 답은 더 시도하지 않는다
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

        // 쉬는 동안은 부르지 않는다
        assertThat(interpretJob.interpretPending()).isZero()
        verify(interpreter, times(1)).interpret(any(PaymentInfo::class.java) ?: payment(), anyString(), anyList())

        interpretJob.resume()
        assertThat(interpretJob.interpretPending()).isEqualTo(1)
        assertThat(itemRepository.findAll().single().name).isEqualTo("치킨")
    }

    @Test
    fun `분류 바꾸기 버튼으로 결제와 품목의 분류를 고친다`() {
        `when`(anyInterpret()).thenReturn(listOf(coke, chicken))
        answered("치킨이랑 콜라")
        interpretJob.interpretPending()
        val transaction = transactionRepository.findAll().single()

        // 1단계 대분류: 소분류가 있으면 소분류 단계로, 없으면 (보험) 바로 고른다
        val picker = command("/lg recat ${transaction.id}")
        assertThat(picker.text).contains("어떤 분류로 바꿀까옹")
        val majors = picker.buttons.flatten().associate { it.text to it.callback }
        assertThat(majors).containsEntry("✔ 식비", "/lg recat ${transaction.id} 1")
            .containsEntry("보험", "/lg setcat ${transaction.id} ${categoryService.choices(chatId).indexOf(Category("보험")) + 1}")
            .containsKey("↩️ 그대로")

        // 2단계 소분류
        val minors = command("/lg recat ${transaction.id} 1")
        assertThat(minors.text).contains("식비 의 어느 분류일까옹")
        assertThat(minors.buttons.flatten().map { it.text }).contains("✔ 배달", "데이트", "← 대분류", "↩️ 그대로").doesNotContain("보험")
        assertThat(command("/lg recat ${transaction.id} 99").text).contains("분류 목록이 바뀌었다옹")

        val date = categoryService.choices(chatId).indexOf(Category("식비", "데이트")) + 1
        val changed = command("/lg setcat ${transaction.id} $date")

        assertThat(changed.text).contains("분류를 바꿨다옹", "→ 치킨 18,000원 (식비 > 데이트)")
        assertThat(changed.buttons.flatten().map { it.callback }).containsExactly("/lg recat ${transaction.id}", "/lg del ${transaction.id}")
        assertThat(itemRepository.findAll().map { it.category }).containsOnly(Category("식비", "데이트"))
        assertThat(transactionRepository.findAll().single().category).isEqualTo(Category("식비", "데이트"))

        assertThat(command("/lg setcat ${transaction.id} 999").text).contains("분류 목록이 바뀌었다옹")
        assertThat(command("/lg recat 99999").text).contains("없는 결제다옹")
    }

    private val jpeg = byteArrayOf(1, 2, 3)

    private fun anyImage() = interpreter.interpretImage(any(PaymentInfo::class.java) ?: payment(), any(ByteArray::class.java) ?: jpeg, any(), anyList())

    private fun anyManualImage() = interpreter.interpretManualImage(any(ByteArray::class.java) ?: jpeg, any(), anyList())

    @Test
    fun `질문에 사진으로 답하면 바로 품목을 읽어 답과 함께 저장한다`() {
        `when`(anyImage()).thenReturn(listOf(chicken, coke))
        ingestService.ingestNotification(chatId, "card", "하나0*3*체크승인 김*현 21,000원11/29 17:13 쿠팡이츠")
        questionDispatcher.sendDue()

        val outcome = answerHandler.handlePhoto(chatId, null, "콜라는 동료꺼") { jpeg }

        assertThat(outcome.reply).contains("품목 2개를 읽었다옹")
        assertThat(outcome.answeredText).contains("✅ 쿠팡이츠 21,000원", "→ 치킨 18,000원 (식비 > 배달)")
        assertThat(outcome.answeredButtons.flatten().map { it.text }).containsExactly("🏷 분류 바꾸기", "🗑 삭제")
        val question = questionRepository.findAll().single()
        assertThat(question.answerText).isEqualTo("콜라는 동료꺼 · 📷 치킨, 콜라")
        assertThat(question.interpretedAt).isNotNull()
        assertThat(transactionRepository.findAll().single().category).isEqualTo(Category("식비", "배달"))

        // 이미 읽었으니 해석 작업은 다시 하지 않는다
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
    fun `사진을 읽지 못하면 질문은 그대로 두고, 키가 없으면 사진을 받지도 않는다`() {
        `when`(anyImage()).thenThrow(InterpretException("Claude 가 답을 거절함", retryable = false))
        ingestService.ingestNotification(chatId, "card", "하나0*3*체크승인 김*현 21,000원11/29 17:13 쿠팡이츠")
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

    @Test
    fun `키가 없으면 해석하지 않고 답만 남긴다`() {
        `when`(interpreter.enabled).thenReturn(false)
        answered("치킨")

        assertThat(interpretJob.interpretPending()).isZero()
        assertThat(questionRepository.findAll().single().answerText).isEqualTo("치킨")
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

    @Test
    fun `분류가 하나도 없으면 채우지 않고 빈 목록, 맞추기는 기타, 추가는 된다`() {
        categoryRepository.deleteAll()

        assertThat(categoryService.list(chatId)).isEmpty()
        assertThat(categoryService.choices(chatId)).isEmpty()
        assertThat(categoryService.resolve(chatId, "식비 > 배달")).isEqualTo(Category.UNKNOWN)
        assertThat(categoryRepository.count()).isZero()

        categoryService.add(chatId, "식비", "배달")
        assertThat(categoryService.resolve(chatId, "식비 > 배달")).isEqualTo(Category("식비", "배달"))
    }

    private fun payment() = PaymentInfo("", BigDecimal.ZERO, "KRW", java.time.ZonedDateTime.now(), null)
}
