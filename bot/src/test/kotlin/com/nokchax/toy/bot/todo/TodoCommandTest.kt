package com.nokchax.toy.bot.todo

import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.bot.command.reply
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.todo.TodoCleaner
import com.nokchax.toy.common.todo.TodoService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean

@SpringBootTest
@ActiveProfiles("test")
class TodoCommandTest(
    @Autowired private val todoService: TodoService,
    @Autowired private val dispatcher: CommandDispatcher,
    @Autowired private val todoCleaner: TodoCleaner,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    private val chatId = 100L

    private fun send(text: String) = dispatcher.reply(chatId, text)

    private fun callbacks(response: TextResponse) = response.buttons.flatten().map { it.callback }

    @BeforeEach
    fun setUp() = todoCleaner.clear()

    @Test
    fun `추가하면 남은 목록과 할 일마다 완료 버튼을 준다`() {
        send("/td add 우유 사기")
        val added = send("/todo a 세탁소 들르기")

        val (milk, laundry) = todoService.list(chatId)
        assertThat(added.text).isEqualTo("➕ 세탁소 들르기 추가했다옹\n\n📝 할 일 2개\n#${milk.id} 우유 사기\n#${laundry.id} 세탁소 들르기")
        assertThat(added.buttons.map { row -> row.single().text }).containsExactly("✅ 우유 사기", "✅ 세탁소 들르기", "✏️ 고치기")
        assertThat(callbacks(added)).containsExactly("/td done ${milk.id}", "/td done ${laundry.id}", "/td edit")
        assertThat(callbacks(send("/td"))).isEqualTo(callbacks(added)).isEqualTo(callbacks(send("/td list")))
    }

    @Test
    fun `완료 버튼을 누르면 남은 목록과 되돌리기 버튼을 주고, 되돌리면 다시 나온다`() {
        val milk = todoService.add(chatId, "우유 사기")
        val laundry = todoService.add(chatId, "세탁소 들르기")

        val done = send("/td done ${milk.id}")
        assertThat(done.text).isEqualTo("✅ 우유 사기 완료다옹\n\n📝 할 일 1개\n#${laundry.id} 세탁소 들르기")
        assertThat(callbacks(done)).containsExactly("/td done ${laundry.id}", "/td edit", "/td undo ${milk.id}")

        val undone = send("/td undo ${milk.id}")
        assertThat(undone.text).startsWith("↩️ 우유 사기 되돌렸다옹\n\n📝 할 일 2개")
        assertThat(callbacks(undone)).containsExactly("/td done ${milk.id}", "/td done ${laundry.id}", "/td edit")
    }

    @Test
    fun `예전 목록의 버튼을 또 눌러도 오류 없이 지금 목록을 준다`() {
        val milk = todoService.add(chatId, "우유 사기")

        val first = send("/td done ${milk.id}")

        assertThat(first.text).contains("📝 남은 할 일이 없다옹")
        assertThat(send("/td done ${milk.id}")).isEqualTo(first)
    }

    @Test
    fun `내용으로 완료하고, id 없이 가장 최근 것을 되돌린다`() {
        send("/td add 우유 사기")

        assertThat(send("/td done 우유").text).startsWith("✅ 우유 사기 완료다옹")
        assertThat(send("/td undo").text).startsWith("↩️ 우유 사기 되돌렸다옹")
        assertThat(send("/td undo").text).isEqualTo("되돌릴 할 일이 없다옹")
        assertThat(send("/td undo 우유").text).isEqualTo("/td undo [id]")
    }

    @Test
    fun `add 를 빠뜨린 글은 추가하지 않고 사용법으로 답한다`() {
        assertThat(send("/td 우유 사기").text).startsWith("/td add <할 일>")
        assertThat(send("/td add").text).startsWith("/td add <할 일>")
        assertThat(todoService.list(chatId)).isEmpty()
    }

    @Test
    fun `길고 많은 할 일도 텔레그램 한도 안에서 보여 주고, 완료하면 가려진 것이 이어서 나온다`() {
        val todos = (1..32).map { todoService.add(chatId, "$it ".padEnd(100, '가')) }

        val list = send("/td")
        assertThat(list.text).contains("할 일 32개", "… 외 2개").hasSizeLessThan(TELEGRAM_TEXT_LIMIT)
        assertThat(callbacks(list).filter { it.startsWith("/td done") }).hasSize(30).doesNotContain("/td done ${todos[30].id}")

        val done = send("/td done ${todos.first().id}")
        assertThat(done.text).contains("… 외 1개").hasSizeLessThan(TELEGRAM_TEXT_LIMIT)
        assertThat(callbacks(done)).contains("/td done ${todos[30].id}")
    }

    @Test
    fun `도움말에 할 일 명령이 나온다`() {
        assertThat(send("/help").text).contains("/todo — 할 일", "/td add <할 일>", "/td edit <할 일> <새 내용>", "/td done <할 일>", "/td undo [id]")
    }

    companion object {
        private const val TELEGRAM_TEXT_LIMIT = 4096
    }
}
