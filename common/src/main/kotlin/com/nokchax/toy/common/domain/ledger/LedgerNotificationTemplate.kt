package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository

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

interface LedgerNotificationTemplateRepository : JpaRepository<LedgerNotificationTemplate, Long> {
    fun findAllByOrderById(): List<LedgerNotificationTemplate>

    fun findFirstByPattern(pattern: String): LedgerNotificationTemplate?
}
