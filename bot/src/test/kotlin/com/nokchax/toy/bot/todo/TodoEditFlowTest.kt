package com.nokchax.toy.bot.todo

import com.nokchax.toy.bot.command.AskResponse
import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.reply
import com.nokchax.toy.bot.ledger.LedgerAnswerHandler
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.ledger.ChatDirection
import com.nokchax.toy.common.domain.ledger.LedgerChatMessageRepository
import com.nokchax.toy.common.ledger.chat.LedgerChatService
import com.nokchax.toy.common.todo.TodoCleaner
import com.nokchax.toy.common.todo.TodoService
import com.nokchax.toy.common.todo.TodoView
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.time.ZonedDateTime

@SpringBootTest
@ActiveProfiles("test")
class TodoEditFlowTest(
    @Autowired private val todoService: TodoService,
    @Autowired private val dispatcher: CommandDispatcher,
    @Autowired private val answerHandler: LedgerAnswerHandler,
    @Autowired private val chatService: LedgerChatService,
    @Autowired private val todoCleaner: TodoCleaner,
    @Autowired private val chatRepository: LedgerChatMessageRepository,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    private val chatId = 100L

    private fun send(text: String) = dispatcher.reply(chatId, text)

    private fun contents() = todoService.list(chatId).map { it.content }

    private fun ask(todo: TodoView) = dispatcher.dispatch(BotRequest.parse("/td edit ${todo.id}", chatId)!!) as AskResponse

    /** 물음을 [ASKED_MESSAGE_ID] 번 메시지로 보낸 것처럼 남긴다 */
    private fun askSent(todo: TodoView) = chatService.record(chatId, ChatDirection.OUT, ask(todo).text, telegramMessageId = ASKED_MESSAGE_ID)

    @BeforeEach
    fun setUp() {
        todoCleaner.clear()
        chatRepository.deleteAll()
    }

    @Test
    fun `번호나 이름 일부와 새 내용을 보내면 고치고 전후와 남은 목록을 준다`() {
        val milk = todoService.add(chatId, "우유 사기")

        assertThat(send("/td edit ${milk.id} 우유 2개 사기").text).isEqualTo("✏️ 고쳤다옹: 우유 사기 → 우유 2개 사기\n\n📝 할 일 1개\n#${milk.id} 우유 2개 사기")
        assertThat(send("/td e 우유 두유 사기").text).startsWith("✏️ 고쳤다옹: 우유 2개 사기 → 두유 사기")
        assertThat(send("/td edit \"두유 사기\" 빵 사기").text).startsWith("✏️ 고쳤다옹: 두유 사기 → 빵 사기")
        assertThat(contents()).containsExactly("빵 사기")
    }

    @Test
    fun `고치지 못하면 이유를 알려 준다`() {
        val milk = todoService.add(chatId, "우유 사기")
        todoService.add(chatId, "빵 사기")

        assertThat(send("/td edit 빨래 이불 빨래").text).isEqualTo("없는 할 일이다옹: 빨래")
        assertThat(send("/td edit 우유 빵 사기").text).isEqualTo("이미 있는 할 일이다옹: 빵 사기")
        todoService.done(chatId, "${milk.id}", ZonedDateTime.now())
        assertThat(send("/td edit ${milk.id}").text).isEqualTo("완료한 할 일은 고칠 수 없다옹. 먼저 되돌려줘라옹: 우유 사기")
        assertThat(contents()).containsExactly("빵 사기")
    }

    @Test
    fun `고치기 버튼은 고를 할 일을 보여 주고, 고르면 새 내용을 답장으로 묻는다`() {
        val milk = todoService.add(chatId, "우유 사기")

        val picking = send("/td edit")
        assertThat(picking.text).isEqualTo("✏️ 어떤 할 일을 고칠까옹?")
        assertThat(picking.buttons.flatten().map { it.text to it.callback }).containsExactly("✏️ 우유 사기" to "/td edit ${milk.id}", "‹ 목록" to "/td list")

        assertThat(ask(milk)).isEqualTo(AskResponse("✏️ #${milk.id} 우유 사기\n새 내용을 이 메시지에 답장으로 보내줘라옹", "우유 사기"))
    }

    @Test
    fun `물음에 답장하면 그 글로 고치고, 잘못 보냈으면 같은 물음에 다시 답장할 수 있다`() {
        val milk = todoService.add(chatId, "우유 사기")
        todoService.add(chatId, "빵 사기")
        askSent(milk)

        assertThat(answerHandler.handle(chatId, ASKED_MESSAGE_ID, "빵 사기").reply).isEqualTo("이미 있는 할 일이다옹: 빵 사기")
        val outcome = answerHandler.handle(chatId, ASKED_MESSAGE_ID, "우유 2개 사기")

        assertThat(outcome.reply).startsWith("✏️ 고쳤다옹: 우유 사기 → 우유 2개 사기\n\n📝 할 일 2개")
        assertThat(outcome.buttons.flatten().map { it.callback }).contains("/td done ${milk.id}", "/td edit")
        assertThat(contents()).containsExactly("우유 2개 사기", "빵 사기")
    }

    @Test
    fun `물음이 아닌 메시지에 한 답장이나 답장이 아닌 글로는 고치지 않는다`() {
        val milk = todoService.add(chatId, "우유 사기")
        askSent(milk)
        chatService.record(chatId, ChatDirection.OUT, send("/td").text, telegramMessageId = LIST_MESSAGE_ID)

        answerHandler.handle(chatId, LIST_MESSAGE_ID, "두유 사기")
        answerHandler.handle(chatId, null, "두유 사기")

        assertThat(contents()).containsExactly("우유 사기")
    }

    @Test
    fun `가장 긴 할 일도 물을 수 있다`() {
        val long = todoService.add(chatId, "가".repeat(100))

        assertThat(ask(long).placeholder).hasSize(AskResponse.MAX_PLACEHOLDER)
    }

    companion object {
        private const val ASKED_MESSAGE_ID = 900
        private const val LIST_MESSAGE_ID = 901
    }
}
