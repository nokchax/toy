package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import com.nokchax.toy.common.function.ellipsis
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import org.springframework.data.domain.Limit
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import java.time.Duration
import java.time.ZonedDateTime

@Entity
@Table(name = "ledger_raw_messages")
class LedgerRawMessage(
    @Column(nullable = false)
    val chatId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    val source: LedgerRawSource,

    @Column(length = SENDER_LENGTH)
    val sender: String?,

    @Column(nullable = false, length = BODY_LENGTH)
    val body: String,

    @Column(nullable = false, length = 64)
    val bodyHash: String,

    @Column(nullable = false)
    val receivedAt: ZonedDateTime,
) : BaseEntity() {

    @Column
    val receivedSlot: Long? = receivedAt.toEpochSecond() / REPEAT_WINDOW.seconds

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    var parseStatus: LedgerParseStatus = LedgerParseStatus.PENDING
        protected set

    @Column(length = ERROR_LENGTH)
    var parseError: String? = null
        protected set

    fun markParsed() = mark(LedgerParseStatus.PARSED, null)

    fun markIgnored(reason: String) = mark(LedgerParseStatus.IGNORED, reason)

    fun markFailed(reason: String) = mark(LedgerParseStatus.FAILED, reason)

    fun awaitTemplate(reason: String) = mark(LedgerParseStatus.PENDING, reason)

    fun dismiss(reason: String) = mark(LedgerParseStatus.DISMISSED, reason)

    fun reopen() = mark(LedgerParseStatus.PENDING, null)

    private fun mark(status: LedgerParseStatus, reason: String?) {
        parseStatus = status
        parseError = reason?.ellipsis(ERROR_LENGTH)
    }

    companion object {
        const val SENDER_LENGTH = 64
        const val BODY_LENGTH = 4000
        private const val ERROR_LENGTH = 1000

        val REPEAT_WINDOW: Duration = Duration.ofMinutes(10)
    }
}

enum class LedgerRawSource {
    NOTIFICATION,
}

enum class LedgerParseStatus {
    PENDING,
    PARSED,
    IGNORED,
    FAILED,
    DISMISSED,
}

interface LedgerRawMessageRepository : JpaRepository<LedgerRawMessage, Long> {
    fun existsByChatIdAndBodyHashAndReceivedAtGreaterThanAndReceivedAtLessThan(chatId: Long, bodyHash: String, from: ZonedDateTime, to: ZonedDateTime): Boolean

    fun findAllByChatIdOrderByIdDesc(chatId: Long): List<LedgerRawMessage>

    fun findTop100ByChatIdOrderByIdDesc(chatId: Long): List<LedgerRawMessage>

    fun findTop100ByChatIdAndParseStatusOrderByIdDesc(chatId: Long, parseStatus: LedgerParseStatus): List<LedgerRawMessage>

    @Query("SELECT m.id FROM LedgerRawMessage m WHERE m.chatId = :chatId AND m.parseStatus IN :statuses ORDER BY m.id")
    fun findIdsByStatus(chatId: Long, statuses: Collection<LedgerParseStatus>): List<Long>

    @Query(
        """
        SELECT m FROM LedgerRawMessage m
        WHERE m.parseStatus = com.nokchax.toy.common.domain.ledger.LedgerParseStatus.PENDING
          AND NOT EXISTS (SELECT p.id FROM LedgerTemplateProposal p WHERE p.rawMessageId = m.id)
        ORDER BY m.id
        """,
    )
    fun findDraftTargets(limit: Limit): List<LedgerRawMessage>
}

fun LedgerRawMessageRepository.findOf(transaction: LedgerTransaction): LedgerRawMessage? = transaction.rawMessageId?.let { findById(it).orElse(null) }
