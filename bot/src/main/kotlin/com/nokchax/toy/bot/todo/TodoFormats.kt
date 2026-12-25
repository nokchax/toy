package com.nokchax.toy.bot.todo

import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.todo.TodoView

object TodoFormats {
    fun list(todos: List<TodoView>): String {
        if (todos.isEmpty()) return "📝 남은 할 일이 없다옹. /td add 우유 사기 처럼 넣어줘라옹"
        val lines = todos.take(MAX_SHOWN).map { "#${it.id} ${it.content}" }
        return (listOf("📝 할 일 ${todos.size}개") + lines + hidden(todos.size - MAX_SHOWN)).joinToString("\n")
    }

    /** 할 일마다 한 줄. 옆 버튼을 잘못 누르지 않게 나란히 두지 않는다 */
    fun doneButtons(todos: List<TodoView>): List<List<Button>> = todos.take(MAX_SHOWN).map { listOf(Button("✅ ${label(it)}", "/td done ${it.id}")) }

    fun undoButtons(done: TodoView): List<List<Button>> = listOf(listOf(Button("↩️ 되돌리기: ${label(done)}", "/td undo ${done.id}")))

    fun added(todo: TodoView) = "➕ ${todo.content} 추가했다옹"

    fun done(todo: TodoView) = "✅ ${todo.content} 완료다옹"

    fun undone(todo: TodoView) = "↩️ ${todo.content} 되돌렸다옹"

    private fun hidden(count: Int): List<String> = if (count > 0) listOf("… 외 ${count}개 (완료하면 이어서 보인다옹)") else emptyList()

    private fun label(todo: TodoView) = todo.content.ellipsis(BUTTON_LENGTH)

    /** 가장 긴 할 일로 채워도 텔레그램 메시지 한도(4096자)를 넘지 않는 수 */
    private const val MAX_SHOWN = 30
    private const val BUTTON_LENGTH = 30
}
