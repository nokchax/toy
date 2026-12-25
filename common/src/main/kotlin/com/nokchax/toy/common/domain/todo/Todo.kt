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

    @Column(nullable = false, length = CONTENT_LENGTH)
    val content: String,
) : BaseEntity() {

    var doneAt: ZonedDateTime? = null
        protected set

    val done: Boolean get() = doneAt != null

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
