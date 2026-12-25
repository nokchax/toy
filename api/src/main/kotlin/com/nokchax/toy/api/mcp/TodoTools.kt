package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.todo.TodoService
import com.nokchax.toy.common.todo.TodoView
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class TodoTools(
    private val todoService: TodoService,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @McpTool(name = "todo_list", description = "남은 할 일 목록 (날짜 없는 할 일, 넣은 순서): id · 내용. 완료한 것은 나오지 않는다")
    fun list(): List<TodoView> = todoService.list(chatId)

    @McpTool(name = "todo_add", description = "날짜 없는 할 일 추가. 날짜 · 시각이 있으면 calendar_add, 되풀이하면 habit_add 를 쓴다. 추가한 할 일을 돌려준다")
    fun add(
        @McpToolParam(description = "할 일 (100자까지, 예: 우유 사기)") content: String,
    ): TodoView = todoService.add(chatId, content)

    @McpTool(name = "todo_done", description = "할 일 완료. 목록에서 빠진다 (todo_undo 로 되돌릴 수 있다). 완료한 할 일을 돌려준다")
    fun done(
        @McpToolParam(description = "할 일 id 또는 내용 (일부만 줘도 하나로 정해지면 된다)") todo: String,
    ): TodoView = todoService.done(chatId, todo, clock.now())

    @McpTool(name = "todo_undo", description = "완료한 할 일을 목록으로 되돌린다. 되돌린 할 일을 돌려준다")
    fun undo(
        @McpToolParam(description = "할 일 id. 없으면 가장 최근에 완료한 것", required = false) id: Long?,
    ): TodoView = todoService.undo(chatId, id)
}
