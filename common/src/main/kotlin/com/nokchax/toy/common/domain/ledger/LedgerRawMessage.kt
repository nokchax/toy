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

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    var parseStatus: LedgerParseStatus = LedgerParseStatus.PENDING
        protected set

    @Column(length = 1000)
    var parseError: String? = null
        protected set

    fun markParsed() {
        parseStatus = LedgerParseStatus.PARSED
        parseError = null
    }

    fun markIgnored(reason: String) {
        parseStatus = LedgerParseStatus.IGNORED
        parseError = reason.ellipsis(1000)
    }

    fun markFailed(reason: String) {
        parseStatus = LedgerParseStatus.FAILED
        parseError = reason.ellipsis(1000)
    }

    fun awaitTemplate(reason: String) {
        parseStatus = LedgerParseStatus.PENDING
        parseError = reason.ellipsis(1000)
    }

    fun dismiss(reason: String) {
        parseStatus = LedgerParseStatus.DISMISSED
        parseError = reason.ellipsis(1000)
    }

    fun reopen() {
        parseStatus = LedgerParseStatus.PENDING
        parseError = null
    }

    companion object {
        const val SENDER_LENGTH = 64
        const val BODY_LENGTH = 4000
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
    fun existsByChatIdAndBodyHash(chatId: Long, bodyHash: String): Boolean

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
