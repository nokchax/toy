package com.nokchax.toy.common.todo

import com.nokchax.toy.common.domain.todo.TodoRepository
import org.springframework.stereotype.Component

/** 테스트가 남긴 할 일을 비운다 */
@Component
class TodoCleaner(private val todoRepository: TodoRepository) {
    fun clear() = todoRepository.deleteAll()
}
