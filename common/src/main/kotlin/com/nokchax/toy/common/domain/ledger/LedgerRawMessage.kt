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

/** 받은 결제 알림 원문. 파싱에 실패해도 남겨 두고, 파서를 고친 뒤 다시 돌린다 */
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

    /** 실패 사유, 또는 결제가 아니라고 본 이유 */
    @Column(length = ERROR_LENGTH)
    var parseError: String? = null
        protected set

    fun markParsed() = mark(LedgerParseStatus.PARSED, null)

    fun markIgnored(reason: String) = mark(LedgerParseStatus.IGNORED, reason)

    fun markFailed(reason: String) = mark(LedgerParseStatus.FAILED, reason)

    /** 맞는 템플릿이 없는 새 형식: 처리 전(PENDING)으로 두고 템플릿 초안을 기다린다 */
    fun awaitTemplate(reason: String) = mark(LedgerParseStatus.PENDING, reason)

    /** 결제가 아니라고 사람이 지웠다. 다시 처리(reprocess)해도 결제로 만들지 않는다 */
    fun dismiss(reason: String) = mark(LedgerParseStatus.DISMISSED, reason)

    /** 지운 것을 되돌린다: 처리 전으로 */
    fun reopen() = mark(LedgerParseStatus.PENDING, null)

    private fun mark(status: LedgerParseStatus, reason: String?) {
        parseStatus = status
        parseError = reason?.ellipsis(ERROR_LENGTH)
    }

    companion object {
        const val SENDER_LENGTH = 64
        const val BODY_LENGTH = 4000
        private const val ERROR_LENGTH = 1000
    }
}

enum class LedgerRawSource {
    /** 폰의 알림 (MacroDroid 가 external /hook/notifications 로 보낸다) */
    NOTIFICATION,
}

enum class LedgerParseStatus {
    /** 아직 파싱하지 않음, 또는 맞는 템플릿이 없어 새 템플릿 승인을 기다림 */
    PENDING,
    PARSED,

    /** 결제 알림이 아님 (광고 등) */
    IGNORED,
    FAILED,

    /** 결제로 만들었다가 사람이 "결제 아님" 으로 지움 (봇 🗑 삭제 · MCP ledger_delete_transaction). 다시 처리하지 않는다 */
    DISMISSED,
}

interface LedgerRawMessageRepository : JpaRepository<LedgerRawMessage, Long> {
    fun existsByChatIdAndBodyHash(chatId: Long, bodyHash: String): Boolean

    fun findAllByChatIdOrderByIdDesc(chatId: Long): List<LedgerRawMessage>

    fun findTop100ByChatIdOrderByIdDesc(chatId: Long): List<LedgerRawMessage>

    fun findTop100ByChatIdAndParseStatusOrderByIdDesc(chatId: Long, parseStatus: LedgerParseStatus): List<LedgerRawMessage>

    @Query("SELECT m.id FROM LedgerRawMessage m WHERE m.chatId = :chatId AND m.parseStatus IN :statuses ORDER BY m.id")
    fun findIdsByStatus(chatId: Long, statuses: Collection<LedgerParseStatus>): List<Long>

    /** 맞는 템플릿이 없어 PENDING 으로 남았고 아직 초안이 없는 원문 (오래된 것부터) */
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
