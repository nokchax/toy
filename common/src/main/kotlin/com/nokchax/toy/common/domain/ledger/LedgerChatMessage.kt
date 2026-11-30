package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.ZonedDateTime

/** 봇과 주고받은 메시지 하나. 일반 글을 Claude 가 처리 방법을 고를 때 최근 대화로 넘긴다 */
@Entity
@Table(name = "ledger_chat_messages")
class LedgerChatMessage(
    @Column(nullable = false)
    val chatId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    val direction: ChatDirection,

    val telegramMessageId: Int?,

    val replyToMessageId: Int?,

    @Column(nullable = false, length = TEXT_LENGTH)
    val text: String,

    val transactionId: Long?,
) : BaseEntity() {
    companion object {
        const val TEXT_LENGTH = 1000
    }
}

enum class ChatDirection {
    /** 사람 → 봇 */
    IN,

    /** 봇 → 사람 (보냄 · 고침) */
    OUT,
}

interface LedgerChatMessageRepository : JpaRepository<LedgerChatMessage, Long> {
    fun findTop20ByChatIdOrderByIdDesc(chatId: Long): List<LedgerChatMessage>

    fun findFirstByChatIdAndTelegramMessageIdAndDirectionOrderByIdDesc(chatId: Long, telegramMessageId: Int, direction: ChatDirection): LedgerChatMessage?

    @Modifying
    @Query("delete from LedgerChatMessage m where m.createdAt < :before")
    fun deleteOlderThan(before: ZonedDateTime): Int
}
