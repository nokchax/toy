package com.nokchax.toy.bot.todo

import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.common.ledger.chat.LedgerChatService
import com.nokchax.toy.common.todo.TodoService
import org.springframework.stereotype.Component

/** "새 내용을 답장으로" 물은 메시지에 온 답장으로 그 할 일을 고친다 */
@Component
class TodoEditReply(
    private val todoService: TodoService,
    private val chatService: LedgerChatService,
) {
    /** 물은 메시지에 한 답장이 아니면 null */
    fun answer(chatId: Long, replyToMessageId: Int, text: String): TextResponse? {
        val asked = chatService.botMessage(chatId, replyToMessageId) ?: return null
        val id = TodoFormats.askedTodoId(asked.text) ?: return null
        val edited = todoService.edit(chatId, id.toString(), text)
        return TodoFormats.withList(TodoFormats.edited(edited), todoService.list(chatId))
    }
}
