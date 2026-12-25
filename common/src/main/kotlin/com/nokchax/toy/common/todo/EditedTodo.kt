package com.nokchax.toy.common.todo

/** 고친 할 일. 엉뚱한 것을 고쳤을 때 알아보고 되돌릴 수 있게 고치기 전 내용([before])도 준다 */
data class EditedTodo(val before: String, val todo: TodoView)
