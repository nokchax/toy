package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import com.nokchax.toy.common.function.ellipsis
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table

@Entity
@Table(name = "ledger_notification_templates")
class LedgerNotificationTemplate(
    @Column(nullable = false, length = NAME_LENGTH)
    val name: String,

    @Column(nullable = false, length = 1000)
    val pattern: String,

    @Column(length = 1000)
    val fieldMappings: String?,

    @Column(nullable = false, length = 5)
    val isPayment: Boolean,
) : BaseEntity() {
    companion object {
        const val NAME_LENGTH = 64
    }
}

@Entity
@Table(name = "ledger_notification_filters")
class LedgerNotificationFilter(
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    val type: LedgerNotificationFilterType,

    @Column(name = "filter_values", nullable = false, length = VALUES_LENGTH)
    var filterValues: String,
) : BaseEntity() {
    val values: List<String> get() = filterValues.lines().map { it.trim() }.filter { it.isNotEmpty() }

    fun change(values: List<String>) {
        filterValues = values.joinToString("\n")
    }

    companion object {
        const val VALUES_LENGTH = 2000
    }
}

enum class LedgerNotificationFilterType {
    SENDER,

    SENDER_EXCLUDE,
}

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

    @Column(length = 1000)
    var error: String? = null
        protected set

    @Column(name = "telegram_message_id")
    var telegramMessageId: Int? = null
        protected set

    var templateId: Long? = null
        protected set

    val open: Boolean get() = status == LedgerTemplateProposalStatus.DRAFTED || status == LedgerTemplateProposalStatus.ASKED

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

    fun closed() {
        status = LedgerTemplateProposalStatus.CLOSED
    }

    companion object {
        fun failed(chatId: Long, rawMessageId: Long, reason: String) = LedgerTemplateProposal(chatId, rawMessageId, null, null, null, true).apply {
            status = LedgerTemplateProposalStatus.FAILED
            error = reason.ellipsis(1000)
        }
    }
}

enum class LedgerTemplateProposalStatus {
    DRAFTED,
    ASKED,
    APPROVED,
    REJECTED,

    FAILED,

    CLOSED,
}
