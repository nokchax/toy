package com.nokchax.toy.common.todo

import com.nokchax.toy.common.domain.todo.TodoRepository
import com.nokchax.toy.common.exception.BotException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import java.time.ZoneId
import java.time.ZonedDateTime

@SpringBootTest
class TodoServiceTest(
    @Autowired private val todoService: TodoService,
    @Autowired private val todoRepository: TodoRepository,
    @Autowired private val todoCleaner: TodoCleaner,
) {
    private val chatId = 100L
    private val noon = ZonedDateTime.of(2026, 12, 25, 12, 0, 0, 0, ZoneId.of("Asia/Seoul"))

    private fun contents() = todoService.list(chatId).map { it.content }

    @BeforeEach
    fun setUp() = todoCleaner.clear()

    @Test
    fun `완료하면 목록에서 빠지고, 되돌리면 제자리로 돌아온다`() {
        val milk = todoService.add(chatId, "우유  사기 ")
        todoService.add(chatId, "세탁소 들르기")
        assertThat(contents()).containsExactly("우유 사기", "세탁소 들르기")

        assertThat(todoService.done(chatId, "${milk.id}", noon).done).isTrue()
        assertThat(contents()).containsExactly("세탁소 들르기")

        assertThat(todoService.undo(chatId, milk.id).done).isFalse()
        assertThat(contents()).containsExactly("우유 사기", "세탁소 들르기")
    }

    @Test
    fun `이미 완료한 것을 또 완료해도 처음 완료한 시각이 남는다`() {
        val milk = todoService.add(chatId, "우유 사기")

        todoService.done(chatId, "${milk.id}", noon)
        assertThat(todoService.done(chatId, "#${milk.id}", noon.plusHours(1)).done).isTrue()

        assertThat(todoRepository.findById(milk.id).orElseThrow().doneAt!!.toInstant()).isEqualTo(noon.toInstant())
    }

    @Test
    fun `id 없이 되돌리면 가장 최근에 완료한 것부터 돌아온다`() {
        listOf("우유", "빵", "달걀").forEach { todoService.add(chatId, it) }
        todoService.done(chatId, "빵", noon)
        todoService.done(chatId, "우유", noon.plusMinutes(1))

        assertThat(todoService.undo(chatId, null).content).isEqualTo("우유")
        assertThat(todoService.undo(chatId, null).content).isEqualTo("빵")
        assertThatThrownBy { todoService.undo(chatId, null) }.isInstanceOf(BotException::class.java).hasMessage("되돌릴 할 일이 없다옹")
    }

    @Test
    fun `내용 일부로 찾고, 여럿이면 고르지 않으며, 내용이 똑같은 것이 먼저다`() {
        listOf("우유", "우유 사기", "우유 버리기", "Call Mom").forEach { todoService.add(chatId, it) }

        assertThat(todoService.done(chatId, "mom", noon).content).isEqualTo("Call Mom")
        assertThat(todoService.done(chatId, "우유", noon).content).isEqualTo("우유")
        assertThatThrownBy { todoService.done(chatId, "우유", noon) }.hasMessage("[우유] 이 든 할 일이 여럿이다옹: 우유 사기, 우유 버리기")
        assertThatThrownBy { todoService.done(chatId, "빨래", noon) }.hasMessage("없는 할 일이다옹: 빨래")
        assertThatThrownBy { todoService.done(chatId, " ", noon) }.hasMessage("어떤 할 일인지 알려줘라옹")
    }

    @Test
    fun `빈 글 · 너무 긴 글 · 이미 있는 할 일은 거절하고, 완료한 것과 같은 글은 다시 넣을 수 있다`() {
        todoService.add(chatId, "우유 사기")

        assertThatThrownBy { todoService.add(chatId, "  ") }.hasMessage("할 일이 비었다옹")
        assertThatThrownBy { todoService.add(chatId, "가".repeat(101)) }.hasMessage("할 일은 100자까지다옹")
        assertThatThrownBy { todoService.add(chatId, "우유 사기") }.hasMessage("이미 있는 할 일이다옹: 우유 사기")
        todoService.done(chatId, "우유 사기", noon)
        assertThat(todoService.add(chatId, "우유 사기").done).isFalse()
        assertThat(todoService.add(chatId, "가".repeat(100)).content).hasSize(100)
    }

    @Test
    fun `고치면 자리는 그대로 내용만 바뀌고, 고치기 전 내용을 알려 준다`() {
        val milk = todoService.add(chatId, "우유 사기")
        todoService.add(chatId, "세탁소 들르기")

        val edited = todoService.edit(chatId, "우유", " 우유  2개 사기 ")

        assertThat(edited).isEqualTo(EditedTodo("우유 사기", TodoView(milk.id, "우유 2개 사기", done = false)))
        assertThat(contents()).containsExactly("우유 2개 사기", "세탁소 들르기")
        assertThat(todoService.edit(chatId, "#${milk.id}", "우유 2개 사기").todo.content).isEqualTo("우유 2개 사기")
    }

    @Test
    fun `빈 글 · 너무 긴 글 · 다른 할 일과 같은 글로는 고치지 않는다`() {
        val milk = todoService.add(chatId, "우유 사기")
        todoService.add(chatId, "세탁소 들르기")

        assertThatThrownBy { todoService.edit(chatId, "${milk.id}", "  ") }.hasMessage("할 일이 비었다옹")
        assertThatThrownBy { todoService.edit(chatId, "${milk.id}", "가".repeat(101)) }.hasMessage("할 일은 100자까지다옹")
        assertThatThrownBy { todoService.edit(chatId, "${milk.id}", "세탁소 들르기") }.hasMessage("이미 있는 할 일이다옹: 세탁소 들르기")
        assertThat(contents()).containsExactly("우유 사기", "세탁소 들르기")
    }

    @Test
    fun `없는 것과 완료한 것은 고치지 않고, 되돌리면 고칠 수 있다`() {
        val milk = todoService.add(chatId, "우유 사기")
        todoService.done(chatId, "${milk.id}", noon)

        assertThatThrownBy { todoService.edit(chatId, "빨래", "이불 빨래") }.hasMessage("없는 할 일이다옹: 빨래")
        assertThatThrownBy { todoService.edit(chatId, "${milk.id}", "두유 사기") }.hasMessage("완료한 할 일은 고칠 수 없다옹. 먼저 되돌려줘라옹: 우유 사기")
        assertThatThrownBy { todoService.editable(chatId, "${milk.id}") }.hasMessageStartingWith("완료한 할 일은 고칠 수 없다옹")

        todoService.undo(chatId, milk.id)
        assertThat(todoService.edit(chatId, "${milk.id}", "두유 사기").todo.content).isEqualTo("두유 사기")
    }

    @Test
    fun `다른 채팅의 할 일은 보이지도 바뀌지도 않는다`() {
        val milk = todoService.add(chatId, "우유 사기")

        assertThatThrownBy { todoService.edit(999L, "${milk.id}", "두유 사기") }.hasMessage("없는 할 일이다옹: ${milk.id}")
        assertThat(todoService.list(999L)).isEmpty()
        assertThatThrownBy { todoService.done(999L, "${milk.id}", noon) }.hasMessage("없는 할 일이다옹: ${milk.id}")
        assertThatThrownBy { todoService.undo(999L, milk.id) }.hasMessage("없는 할 일이다옹: #${milk.id}")
        assertThat(contents()).containsExactly("우유 사기")
    }
}
