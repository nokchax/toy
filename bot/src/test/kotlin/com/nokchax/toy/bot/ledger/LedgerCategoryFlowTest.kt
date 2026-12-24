package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.reply
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.bot.telegram.stubSend
import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerCategoryRepository
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.ledger.LedgerCleaner
import com.nokchax.toy.common.ledger.category.LedgerCategoryService
import com.nokchax.toy.common.ledger.category.resetTestCategories
import com.nokchax.toy.common.ledger.ingest.LedgerIngestService
import com.nokchax.toy.common.ledger.item.NewItem
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean

/** 분류 목록을 고치고, 결제와 품목의 분류를 바꾼다 */
@SpringBootTest
@ActiveProfiles("test")
class LedgerCategoryFlowTest(
    @Autowired private val ingestService: LedgerIngestService,
    @Autowired private val questionDispatcher: LedgerQuestionDispatcher,
    @Autowired private val answerHandler: LedgerAnswerHandler,
    @Autowired private val interpretJob: LedgerInterpretJob,
    @Autowired private val commandDispatcher: CommandDispatcher,
    @Autowired private val transactionRepository: LedgerTransactionRepository,
    @Autowired private val itemRepository: LedgerItemRepository,
    @Autowired private val categoryRepository: LedgerCategoryRepository,
    @Autowired private val categoryService: LedgerCategoryService,
    @Autowired private val ledgerCleaner: LedgerCleaner,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    @MockitoBean
    private lateinit var interpreter: AnswerInterpreter

    private val chatId = 100L

    private fun anyInterpret() = interpreter.interpret(anyPaymentInfo(), anyString(), anyList())

    @BeforeEach
    fun setUp() {
        ledgerCleaner.clear()
        categoryRepository.resetTestCategories(chatId)
        interpretJob.resume()
        `when`(interpreter.enabled).thenReturn(true)
        sender.stubSend()
    }

    private fun answered(answer: String) {
        ingestService.payCoupangEats(chatId)
        questionDispatcher.sendDue()
        answerHandler.handle(chatId, null, answer)
    }

    private fun command(text: String) = commandDispatcher.reply(chatId, text)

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
    fun `분류 바꾸기 버튼으로 결제와 품목의 분류를 고친다`() {
        `when`(anyInterpret()).thenReturn(listOf(coke, chicken))
        answered("치킨이랑 콜라")
        interpretJob.interpretPending()
        val transaction = transactionRepository.findAll().single()

        val picker = command("/lg recat ${transaction.id}")
        assertThat(picker.text).contains("어떤 분류로 바꿀까옹")
        val majors = picker.buttons.flatten().associate { it.text to it.callback }
        assertThat(majors).containsEntry("✔ 식비", "/lg recat ${transaction.id} 1")
            .containsEntry("보험", "/lg setcat ${transaction.id} ${categoryService.choices(chatId).indexOf(Category("보험")) + 1}")
            .containsKey("↩️ 그대로")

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
}
