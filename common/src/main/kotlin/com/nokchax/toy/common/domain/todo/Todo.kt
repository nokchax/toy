package com.nokchax.toy.common.domain.todo

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import java.time.ZonedDateTime

@Entity
@Table(name = "todos")
class Todo(
    @Column(nullable = false)
    val chatId: Long,

    content: String,
) : BaseEntity() {

    @Column(nullable = false, length = CONTENT_LENGTH)
    var content: String = content
        protected set

    var doneAt: ZonedDateTime? = null
        protected set

    val done: Boolean get() = doneAt != null

    fun edit(content: String) {
        this.content = content
    }

    fun done(at: ZonedDateTime) {
        doneAt = at
    }

    fun reopen() {
        doneAt = null
    }

    companion object {
        const val CONTENT_LENGTH = 100
    }
}

interface TodoRepository : JpaRepository<Todo, Long> {
    fun findAllByChatIdAndDoneAtIsNullOrderById(chatId: Long): List<Todo>

    fun findFirstByChatIdAndDoneAtIsNotNullOrderByDoneAtDescIdDesc(chatId: Long): Todo?
}
