package com.nokchax.toy.common.ledger.chat

import com.nokchax.toy.common.domain.ledger.ChatDirection
import com.nokchax.toy.common.domain.ledger.LedgerChatMessage
import com.nokchax.toy.common.domain.ledger.LedgerChatMessageRepository
import com.nokchax.toy.common.function.ellipsis
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.ZonedDateTime

/**
 * 봇과 주고받은 최근 대화 (ledger_chat_messages). 일반 글을 Claude 가 처리 방법을 고를 때 넘긴다 (LedgerMessageRouter).
 * 기록이 실패해도 메시지 처리는 계속한다.
 */
@Service
class LedgerChatService(
    private val repository: LedgerChatMessageRepository,
) {
    private val log = KotlinLogging.logger {}

    @Transactional
    fun record(chatId: Long, direction: ChatDirection, text: String, telegramMessageId: Int? = null, replyToMessageId: Int? = null, transactionId: Long? = null) {
        try {
            repository.save(LedgerChatMessage(chatId, direction, telegramMessageId, replyToMessageId, text.ifBlank { "(빈 글)" }.ellipsis(LedgerChatMessage.TEXT_LENGTH), transactionId))
        } catch (e: Exception) {
            log.warn(e) { "대화 기록 실패" }
        }
    }

    /** 최근 20개, 오래된 것부터 */
    @Transactional(readOnly = true)
    fun recent(chatId: Long): List<ChatLine> = repository.findTop20ByChatIdOrderByIdDesc(chatId).reversed().map { ChatLine.of(it) }

    /** 사람이 답장한 봇 메시지 (가장 최근에 그 id 로 보내거나 고친 것) */
    @Transactional(readOnly = true)
    fun botMessage(chatId: Long, telegramMessageId: Int): ChatLine? = repository.findFirstByChatIdAndTelegramMessageIdAndDirectionOrderByIdDesc(chatId, telegramMessageId, ChatDirection.OUT)?.let { ChatLine.of(it) }

    @Transactional
    fun deleteOlderThan(before: ZonedDateTime): Int = repository.deleteOlderThan(before)
}

data class ChatLine(
    val direction: ChatDirection,
    val text: String,
    val telegramMessageId: Int?,
    val replyToMessageId: Int?,
    val transactionId: Long?,
    val at: ZonedDateTime,
) {
    companion object {
        fun of(m: LedgerChatMessage) = ChatLine(m.direction, m.text, m.telegramMessageId, m.replyToMessageId, m.transactionId, m.createdAt)
    }
}
