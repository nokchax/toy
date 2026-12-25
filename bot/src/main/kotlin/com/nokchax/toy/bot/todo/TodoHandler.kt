package com.nokchax.toy.bot.todo

import com.nokchax.toy.bot.command.BotCommand
import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.BotResponse
import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.bot.command.CommandHandler
import com.nokchax.toy.bot.command.SubCommand
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.todo.TodoService
import org.springframework.stereotype.Component
import java.time.Clock

@Component
@BotCommand("todo", aliases = ["td"], description = "할 일 (날짜 없는 목록)")
class TodoHandler(
    private val todoService: TodoService,
    private val clock: Clock,
) : CommandHandler {

    /** 하위 명령을 빠뜨린 글(/td 우유 사기)은 추가된 줄 알지 않게 사용법으로 답한다 */
    @SubCommand("", usage = "/td", description = "할 일 목록. 버튼을 누르면 완료")
    fun home(request: BotRequest): TextResponse {
        if (request.args.isNotEmpty()) botError(ADD_USAGE)
        return list(request)
    }

    @SubCommand("list", aliases = ["ls"], description = "할 일 목록")
    fun list(request: BotRequest): TextResponse {
        val todos = todoService.list(request.chatId)
        return TextResponse(TodoFormats.list(todos), TodoFormats.doneButtons(todos) + TodoFormats.editButton(todos))
    }

    @SubCommand("add", aliases = ["a"], usage = ADD_USAGE, description = "할 일 추가")
    fun add(request: BotRequest): TextResponse {
        val added = todoService.add(request.chatId, request.rest(0, ADD_USAGE))
        return withList(request.chatId, TodoFormats.added(added))
    }

    @SubCommand("done", aliases = ["d"], usage = DONE_USAGE, description = "완료. 목록에서 빠진다 (목록의 버튼도 같다)")
    fun done(request: BotRequest): TextResponse {
        val done = todoService.done(request.chatId, request.rest(0, DONE_USAGE), clock.now())
        return withList(request.chatId, TodoFormats.done(done), TodoFormats.undoButtons(done))
    }

    @SubCommand("undo", aliases = ["u"], usage = UNDO_USAGE, description = "완료한 것 되돌리기 (id 가 없으면 가장 최근 것)")
    fun undo(request: BotRequest): TextResponse {
        val id = request.arg(0)?.let { it.removePrefix("#").toLongOrNull() ?: botError(UNDO_USAGE) }
        return withList(request.chatId, TodoFormats.undone(todoService.undo(request.chatId, id)))
    }

    /** 새 내용이 없으면 답장으로 묻고, 할 일도 없으면 고를 목록을 준다 */
    @SubCommand("edit", aliases = ["e"], usage = EDIT_USAGE, description = "내용 고치기 (목록의 고치기 버튼도 같다. 띄어쓴 이름은 따옴표로 묶는다)")
    fun edit(request: BotRequest): BotResponse {
        val todo = request.arg(0) ?: return TodoFormats.pickToEdit(todoService.list(request.chatId))
        if (request.args.size == 1) return TodoFormats.askEdit(todoService.editable(request.chatId, todo))
        val edited = todoService.edit(request.chatId, todo, request.rest(1, EDIT_USAGE))
        return withList(request.chatId, TodoFormats.edited(edited))
    }

    private fun withList(chatId: Long, head: String, lastButtons: List<List<Button>> = emptyList()) = TodoFormats.withList(head, todoService.list(chatId), lastButtons)

    companion object {
        private const val ADD_USAGE = "/td add <할 일> (예: /td add 우유 사기)"
        private const val DONE_USAGE = "/td done <할 일>"
        private const val UNDO_USAGE = "/td undo [id]"
        private const val EDIT_USAGE = "/td edit <할 일> <새 내용> (예: /td edit 3 우유 2개 사기)"
    }
}
