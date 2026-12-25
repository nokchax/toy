package com.nokchax.toy.common.todo

import com.nokchax.toy.common.domain.todo.Todo
import com.nokchax.toy.common.domain.todo.TodoRepository
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.singleSpaced
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.ZonedDateTime

/** 날짜 없는 할 일. 완료하면 목록에서 빠지고, 되돌리면 제자리로 돌아온다 */
@Service
class TodoService(
    private val todoRepository: TodoRepository,
) {
    private val log = KotlinLogging.logger {}

    @Transactional(readOnly = true)
    fun list(chatId: Long): List<TodoView> = open(chatId).map { TodoView.of(it) }

    @Transactional
    fun add(chatId: Long, content: String): TodoView {
        val validContent = validContent(content)
        requireNew(open(chatId), validContent)
        val todo = todoRepository.save(Todo(chatId, validContent))
        log.info { "할 일 추가 #${todo.id}" }
        return TodoView.of(todo)
    }

    /** 고칠 수 있는(완료하지 않은) 할 일 하나 */
    @Transactional(readOnly = true)
    fun editable(chatId: Long, ref: String): TodoView = TodoView.of(findOpen(chatId, ref))

    @Transactional
    fun edit(chatId: Long, ref: String, content: String): EditedTodo {
        val todo = findOpen(chatId, ref)
        val validContent = validContent(content)
        requireNew(open(chatId) - todo, validContent)
        val before = todo.content
        todo.edit(validContent)
        log.info { "할 일 고치기 #${todo.id}" }
        return EditedTodo(before, TodoView.of(todo))
    }

    /** 이미 완료한 것을 id 로 또 완료해도 그대로다 (버튼을 두 번 눌러도 된다) */
    @Transactional
    fun done(chatId: Long, ref: String, at: ZonedDateTime): TodoView {
        val todo = find(chatId, ref)
        if (!todo.done) {
            todo.done(at)
            log.info { "할 일 완료 #${todo.id}" }
        }
        return TodoView.of(todo)
    }

    /** [id] 가 없으면 가장 최근에 완료한 것을 되돌린다 */
    @Transactional
    fun undo(chatId: Long, id: Long?): TodoView {
        val todo = if (id == null) lastDone(chatId) else byId(chatId, id) ?: botError("없는 할 일이다옹: #$id")
        todo.reopen()
        log.info { "할 일 되돌리기 #${todo.id}" }
        return TodoView.of(todo)
    }

    private fun findOpen(chatId: Long, ref: String): Todo {
        val todo = find(chatId, ref)
        if (todo.done) botError("완료한 할 일은 고칠 수 없다옹. 먼저 되돌려줘라옹: ${todo.content}")
        return todo
    }

    private fun requireNew(others: List<Todo>, content: String) {
        if (others.any { it.content == content }) botError("이미 있는 할 일이다옹: $content")
    }

    /** [ref] 는 id(#12, 12) · 내용 · 내용 일부 */
    private fun find(chatId: Long, ref: String): Todo {
        val text = ref.singleSpaced().removePrefix("#")
        if (text.isEmpty()) botError("어떤 할 일인지 알려줘라옹")
        text.toLongOrNull()?.let { id -> byId(chatId, id) }?.let { return it }
        val todos = open(chatId)
        return todos.firstOrNull { it.content == text } ?: byPartOfContent(todos, text)
    }

    private fun byPartOfContent(todos: List<Todo>, part: String): Todo {
        val found = todos.filter { it.content.contains(part, ignoreCase = true) }
        if (found.isEmpty()) botError("없는 할 일이다옹: $part")
        return found.singleOrNull() ?: botError("[$part] 이 든 할 일이 여럿이다옹: ${found.joinToString { it.content }}")
    }

    private fun byId(chatId: Long, id: Long): Todo? = todoRepository.findById(id).orElse(null)?.takeIf { it.chatId == chatId }

    private fun open(chatId: Long): List<Todo> = todoRepository.findAllByChatIdAndDoneAtIsNullOrderById(chatId)

    private fun lastDone(chatId: Long): Todo = todoRepository.findFirstByChatIdAndDoneAtIsNotNullOrderByDoneAtDescIdDesc(chatId) ?: botError("되돌릴 할 일이 없다옹")

    private fun validContent(text: String): String {
        val content = text.singleSpaced()
        if (content.isEmpty()) botError("할 일이 비었다옹")
        if (content.length > Todo.CONTENT_LENGTH) botError("할 일은 ${Todo.CONTENT_LENGTH}자까지다옹")
        return content
    }
}
