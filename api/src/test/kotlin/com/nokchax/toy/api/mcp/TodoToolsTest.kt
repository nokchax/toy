package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.todo.TodoCleaner
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles

@SpringBootTest
@ActiveProfiles("test")
class TodoToolsTest(
    @Autowired private val tools: TodoTools,
    @Autowired private val todoCleaner: TodoCleaner,
) {
    @BeforeEach
    fun setUp() = todoCleaner.clear()

    @Test
    fun `추가한 할 일은 목록에 나오고, 완료하면 빠졌다가 되돌리면 돌아온다`() {
        val milk = tools.add("우유 사기")
        tools.add("세탁소 들르기")
        assertThat(tools.list().map { it.content }).containsExactly("우유 사기", "세탁소 들르기")

        assertThat(tools.done("우유")).extracting("id", "done").containsExactly(milk.id, true)
        assertThat(tools.done("세탁소").done).isTrue()
        assertThat(tools.list()).isEmpty()

        assertThat(tools.undo(null).content).isEqualTo("세탁소 들르기")
        assertThat(tools.undo(milk.id).content).isEqualTo("우유 사기")
        assertThat(tools.list().map { it.content }).containsExactly("우유 사기", "세탁소 들르기")
    }

    @Test
    fun `내용을 고치면 고치기 전 내용과 고친 할 일을 돌려준다`() {
        val milk = tools.add("우유 사기")

        val edited = tools.edit("우유", "우유 2개 사기")

        assertThat(edited.before).isEqualTo("우유 사기")
        assertThat(edited.todo).isEqualTo(milk.copy(content = "우유 2개 사기"))
        assertThat(tools.list()).containsExactly(edited.todo)
    }
}
