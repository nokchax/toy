package com.nokchax.toy.common.ledger.parse

import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterType

data class NotificationFilter(
    val type: LedgerNotificationFilterType,
    val values: List<String>,
) {
    fun reject(sender: String?): String? {
        if (sender == null) return null
        return type.reject(sender, values.any { it.equals(sender, ignoreCase = true) })
    }
}
