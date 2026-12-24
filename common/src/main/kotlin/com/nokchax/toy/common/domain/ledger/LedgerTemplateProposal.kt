package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import com.nokchax.toy.common.function.ellipsis
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository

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

enum class LedgerTemplateProposalStatus(
    val open: Boolean = false,
    val redraftable: Boolean = false,
    private val description: String? = null,
) {
    DRAFTED(open = true),
    ASKED(open = true),
    APPROVED(redraftable = true, description = "승인함"),
    REJECTED(description = "거절함"),
    FAILED(redraftable = true, description = "초안이 맞지 않음"),
    CLOSED(redraftable = true, description = "다른 템플릿으로 처리됨"),
    ;

    val label: String get() = description ?: name
}

interface LedgerTemplateProposalRepository : JpaRepository<LedgerTemplateProposal, Long> {
    fun findByRawMessageId(rawMessageId: Long): LedgerTemplateProposal?

    fun findAllByRawMessageIdIn(rawMessageIds: Collection<Long>): List<LedgerTemplateProposal>

    fun findTop10ByStatusOrderById(status: LedgerTemplateProposalStatus): List<LedgerTemplateProposal>

    fun findTop20ByChatIdAndStatusInOrderByIdDesc(chatId: Long, statuses: Collection<LedgerTemplateProposalStatus>): List<LedgerTemplateProposal>

    fun findAllByChatIdAndStatusIn(chatId: Long, statuses: Collection<LedgerTemplateProposalStatus>): List<LedgerTemplateProposal>
}
