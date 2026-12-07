package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import com.nokchax.toy.common.function.ellipsis
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository

/** 알림 형식과 읽는 규칙 (NotificationTemplate). 모든 채팅이 같이 쓴다. id 순서로 맞춰 본다 */
@Entity
@Table(name = "ledger_notification_templates")
class LedgerNotificationTemplate(
    @Column(nullable = false, length = NAME_LENGTH)
    val name: String,

    @Column(nullable = false, length = 1000)
    val pattern: String,

    /** 한 줄에 key=value (TemplateRule.parseMappings) */
    @Column(length = 1000)
    val fieldMappings: String?,

    @Column(nullable = false, length = 5)
    val isPayment: Boolean,
) : BaseEntity() {
    companion object {
        const val NAME_LENGTH = 64
    }
}

/** 템플릿을 맞춰 보기 전에 거르는 필터 (NotificationFilter). 모든 필터를 통과해야 템플릿으로 넘어간다 */
@Entity
@Table(name = "ledger_notification_filters")
class LedgerNotificationFilter(
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    val type: LedgerNotificationFilterType,

    filterValues: String,
) : BaseEntity() {
    /** 값 목록, 한 줄에 하나 */
    @Column(name = "filter_values", nullable = false, length = VALUES_LENGTH)
    var filterValues: String = filterValues
        protected set

    val values: List<String> get() = filterValues.lines().map { it.trim() }.filter { it.isNotEmpty() }

    fun change(values: List<String>) {
        filterValues = values.joinToString("\n")
    }

    companion object {
        const val VALUES_LENGTH = 2000
    }
}

enum class LedgerNotificationFilterType(
    private val rejects: (listed: Boolean) -> Boolean,
    private val reason: (sender: String) -> String,
) {
    /** 보낸 앱이 목록에 있어야 통과 (보낸 앱이 없는 직접 넣은 알림은 통과) */
    SENDER({ listed -> !listed }, { "받는 앱이 아님 ($it)" }),

    /** 보낸 앱이 목록에 있으면 걸림 (메신저 앱 등) */
    SENDER_EXCLUDE({ listed -> listed }, { "거르는 앱의 알림 ($it)" }),
    ;

    fun reject(sender: String, listed: Boolean): String? = reason(sender).takeIf { rejects(listed) }
}

/** 새 형식 알림의 템플릿 초안 (Claude). 사람이 승인하면 템플릿이 된다. 원문 하나에 하나 */
@Entity
@Table(name = "ledger_template_proposals")
class LedgerTemplateProposal(
    @Column(nullable = false)
    val chatId: Long,

    @Column(nullable = false)
    val rawMessageId: Long,

    @Column(length = LedgerNotificationTemplate.NAME_LENGTH)
    val name: String?,

    @Column(length = 1000)
    val pattern: String?,

    @Column(length = 1000)
    val fieldMappings: String?,

    @Column(nullable = false, length = 5)
    val isPayment: Boolean,
) : BaseEntity() {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    var status: LedgerTemplateProposalStatus = LedgerTemplateProposalStatus.DRAFTED
        protected set

    /** 초안이 원문과 맞지 않은 이유 */
    @Column(length = 1000)
    var error: String? = null
        protected set

    @Column(name = "telegram_message_id")
    var telegramMessageId: Int? = null
        protected set

    var templateId: Long? = null
        protected set

    val open: Boolean get() = status.open

    fun asked(messageId: Int) {
        status = LedgerTemplateProposalStatus.ASKED
        telegramMessageId = messageId
    }

    fun approved(templateId: Long) {
        status = LedgerTemplateProposalStatus.APPROVED
        this.templateId = templateId
    }

    fun rejected() {
        status = LedgerTemplateProposalStatus.REJECTED
    }

    /** 다른 템플릿으로 원문이 처리돼서 더 물을 필요가 없다 */
    fun closed() {
        status = LedgerTemplateProposalStatus.CLOSED
    }

    companion object {
        /** 초안을 만들지 못했거나 원문과 맞지 않음 */
        fun failed(chatId: Long, rawMessageId: Long, reason: String) = LedgerTemplateProposal(chatId, rawMessageId, null, null, null, true).apply {
            status = LedgerTemplateProposalStatus.FAILED
            error = reason.ellipsis(1000)
        }
    }
}

enum class LedgerTemplateProposalStatus(
    val open: Boolean = false,
    val redraftable: Boolean = false,
    private val description: String? = null,
) {
    /** 초안을 만들었고 아직 묻지 않음 (보내기 실패하면 다음에 다시) */
    DRAFTED(open = true),
    ASKED(open = true),
    APPROVED(redraftable = true, description = "승인함"),
    REJECTED(description = "거절함"),

    /** 초안을 만들지 못했거나 원문과 맞지 않음 (원문은 FAILED) */
    FAILED(redraftable = true, description = "초안이 맞지 않음"),

    /** 묻는 사이 다른 템플릿으로 원문이 처리됨 */
    CLOSED(redraftable = true, description = "다른 템플릿으로 처리됨"),
    ;

    val label: String get() = description ?: name
}

interface LedgerNotificationTemplateRepository : JpaRepository<LedgerNotificationTemplate, Long> {
    /** 맞춰 볼 순서 */
    fun findAllByOrderById(): List<LedgerNotificationTemplate>

    fun findFirstByPattern(pattern: String): LedgerNotificationTemplate?
}

interface LedgerNotificationFilterRepository : JpaRepository<LedgerNotificationFilter, Long> {
    fun findAllByOrderById(): List<LedgerNotificationFilter>

    fun findFirstByType(type: LedgerNotificationFilterType): LedgerNotificationFilter?
}

interface LedgerTemplateProposalRepository : JpaRepository<LedgerTemplateProposal, Long> {
    fun findByRawMessageId(rawMessageId: Long): LedgerTemplateProposal?

    fun findAllByRawMessageIdIn(rawMessageIds: Collection<Long>): List<LedgerTemplateProposal>

    fun findTop10ByStatusOrderById(status: LedgerTemplateProposalStatus): List<LedgerTemplateProposal>

    fun findTop20ByChatIdAndStatusInOrderByIdDesc(chatId: Long, statuses: Collection<LedgerTemplateProposalStatus>): List<LedgerTemplateProposal>

    fun findAllByChatIdAndStatusIn(chatId: Long, statuses: Collection<LedgerTemplateProposalStatus>): List<LedgerTemplateProposal>
}
