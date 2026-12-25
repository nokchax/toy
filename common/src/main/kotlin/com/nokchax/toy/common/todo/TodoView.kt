package com.nokchax.toy.common.todo

import com.nokchax.toy.common.domain.todo.Todo

data class TodoView(val id: Long, val content: String, val done: Boolean) {
    companion object {
        fun of(todo: Todo) = TodoView(todo.id, todo.content, todo.done)
    }
}
