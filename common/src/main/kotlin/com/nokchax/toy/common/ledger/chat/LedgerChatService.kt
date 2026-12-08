package com.nokchax.toy.common.ledger.chat

import com.nokchax.toy.common.domain.ledger.ChatDirection
import com.nokchax.toy.common.domain.ledger.LedgerChatMessage
import com.nokchax.toy.common.domain.ledger.LedgerChatMessageRepository
import com.nokchax.toy.common.function.ellipsis
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.ZonedDateTime

@Service
class LedgerChatService(
    private val repository: LedgerChatMessageRepository,
    transactionManager: PlatformTransactionManager,
) {
    private val log = KotlinLogging.logger {}
    private val separate = TransactionTemplate(transactionManager).apply { propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW }

    fun record(chatId: Long, direction: ChatDirection, text: String, telegramMessageId: Int? = null, replyToMessageId: Int? = null, transactionId: Long? = null) {
        try {
            separate.executeWithoutResult {
                repository.save(LedgerChatMessage(chatId, direction, telegramMessageId, replyToMessageId, text.ifBlank { "(빈 글)" }.ellipsis(LedgerChatMessage.TEXT_LENGTH), transactionId))
            }
        } catch (e: Exception) {
            log.warn(e) { "대화 기록 실패" }
        }
    }

    @Transactional(readOnly = true)
    fun recent(chatId: Long): List<ChatLine> = repository.findTop20ByChatIdOrderByIdDesc(chatId).reversed().map { ChatLine.of(it) }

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
