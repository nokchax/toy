package com.nokchax.toy.web.web

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.todo.TodoService
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.servlet.mvc.support.RedirectAttributes
import java.time.Clock

@Controller
class TodoPageController(
    private val todoService: TodoService,
    private val calendarEvents: CalendarEvents,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @GetMapping("/todos")
    fun todos(model: Model): String {
        calendarEvents.prefetch()
        return page(model)
    }

    @PostMapping("/todos")
    fun add(@RequestParam content: String, model: Model): String = try {
        todoService.add(chatId, content)
        "redirect:/todos"
    } catch (e: BotException) {
        model.addAttribute("error", e.message)
        model.addAttribute("content", content)
        page(model)
    }

    /** 고치지 못하면 적은 글을 그대로 둔 채 그 할 일의 고치기 칸을 열어 둔다 */
    @PostMapping("/todos/{id}/edit")
    fun edit(@PathVariable id: Long, @RequestParam content: String, model: Model, redirect: RedirectAttributes): String = try {
        val edited = todoService.edit(chatId, id.toString(), content)
        redirect.addFlashAttribute("notice", "고쳤어요: ${edited.todo.content}")
        "redirect:/todos"
    } catch (e: BotException) {
        model.addAttribute("error", e.message)
        model.addAttribute("editId", id)
        model.addAttribute("editContent", content)
        page(model)
    }

    @PostMapping("/todos/{id}/done")
    fun done(@PathVariable id: Long, redirect: RedirectAttributes): String {
        val todo = todoService.done(chatId, id.toString(), clock.now())
        redirect.addFlashAttribute("notice", "${todo.content} 완료했어요")
        redirect.addFlashAttribute("undoId", todo.id)
        return "redirect:/todos"
    }

    @PostMapping("/todos/{id}/undo")
    fun undo(@PathVariable id: Long, redirect: RedirectAttributes): String {
        val todo = todoService.undo(chatId, id)
        redirect.addFlashAttribute("notice", "${todo.content} 되돌렸어요")
        return "redirect:/todos"
    }

    private fun page(model: Model): String {
        model.addAttribute("todos", todoService.list(chatId))
        return "todos"
    }
}
