package com.nokchax.toy.bot.todo

import com.nokchax.toy.bot.command.AskResponse
import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.todo.EditedTodo
import com.nokchax.toy.common.todo.TodoView

object TodoFormats {
    fun list(todos: List<TodoView>): String {
        if (todos.isEmpty()) return "📝 남은 할 일이 없다옹. /td add 우유 사기 처럼 넣어줘라옹"
        val lines = todos.take(MAX_SHOWN).map { "#${it.id} ${it.content}" }
        return (listOf("📝 할 일 ${todos.size}개") + lines + hidden(todos.size - MAX_SHOWN)).joinToString("\n")
    }

    /** 한 일([head])을 알리고 남은 목록을 이어서 보여 준다 */
    fun withList(head: String, todos: List<TodoView>, lastButtons: List<List<Button>> = emptyList()) = TextResponse("$head\n\n${list(todos)}", doneButtons(todos) + editButton(todos) + lastButtons)

    /** 할 일마다 한 줄. 옆 버튼을 잘못 누르지 않게 나란히 두지 않는다 */
    fun doneButtons(todos: List<TodoView>): List<List<Button>> = todos.take(MAX_SHOWN).map { listOf(Button("✅ ${label(it)}", "/td done ${it.id}")) }

    fun undoButtons(done: TodoView): List<List<Button>> = listOf(listOf(Button("↩️ 되돌리기: ${label(done)}", "/td undo ${done.id}")))

    fun editButton(todos: List<TodoView>): List<List<Button>> = if (todos.isEmpty()) emptyList() else listOf(listOf(Button("✏️ 고치기", "/td edit")))

    fun pickToEdit(todos: List<TodoView>): TextResponse {
        if (todos.isEmpty()) return TextResponse(list(todos))
        val buttons = todos.take(MAX_SHOWN).map { listOf(Button("✏️ ${label(it)}", "/td edit ${it.id}")) }
        return TextResponse("✏️ 어떤 할 일을 고칠까옹?", buttons + listOf(listOf(Button("‹ 목록", "/td list"))))
    }

    /** 답장이 오면 [askedTodoId] 로 어느 할 일을 물었는지 안다 */
    fun askEdit(todo: TodoView) = AskResponse("$ASK_EDIT${todo.id} ${todo.content}\n새 내용을 이 메시지에 답장으로 보내줘라옹", todo.content.ellipsis(AskResponse.MAX_PLACEHOLDER))

    /** [askEdit] 로 물은 메시지가 아니면 null */
    fun askedTodoId(text: String): Long? = text.takeIf { it.startsWith(ASK_EDIT) }?.removePrefix(ASK_EDIT)?.substringBefore(' ')?.toLongOrNull()

    fun edited(edited: EditedTodo) = "✏️ 고쳤다옹: ${edited.before} → ${edited.todo.content}"

    fun added(todo: TodoView) = "➕ ${todo.content} 추가했다옹"

    fun done(todo: TodoView) = "✅ ${todo.content} 완료다옹"

    fun undone(todo: TodoView) = "↩️ ${todo.content} 되돌렸다옹"

    private fun hidden(count: Int): List<String> = if (count > 0) listOf("… 외 ${count}개 (완료하면 이어서 보인다옹)") else emptyList()

    private fun label(todo: TodoView) = todo.content.ellipsis(BUTTON_LENGTH)

    /** 가장 긴 할 일로 채워도 텔레그램 메시지 한도(4096자)를 넘지 않는 수 */
    private const val MAX_SHOWN = 30
    private const val BUTTON_LENGTH = 30
    private const val ASK_EDIT = "✏️ #"
}
