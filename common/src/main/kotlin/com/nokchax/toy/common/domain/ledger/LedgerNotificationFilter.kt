package com.nokchax.toy.common.domain.ledger

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository

@Entity
@Table(name = "ledger_notification_filters")
class LedgerNotificationFilter(
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    val type: LedgerNotificationFilterType,

    filterValues: String,
) : BaseEntity() {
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
    SENDER({ listed -> !listed }, { "받는 앱이 아님 ($it)" }),
    SENDER_EXCLUDE({ listed -> listed }, { "거르는 앱의 알림 ($it)" }),
    ;

    fun reject(sender: String, listed: Boolean): String? = reason(sender).takeIf { rejects(listed) }
}

interface LedgerNotificationFilterRepository : JpaRepository<LedgerNotificationFilter, Long> {
    fun findAllByOrderById(): List<LedgerNotificationFilter>

    fun findFirstByType(type: LedgerNotificationFilterType): LedgerNotificationFilter?
}
