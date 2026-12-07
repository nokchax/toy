package com.nokchax.toy.common.ledger.parse

import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterType

data class NotificationFilter(
    val type: LedgerNotificationFilterType,
    val values: List<String>,
) {
    fun reject(sender: String?): String? {
        // 보낸 앱이 없는 알림(사람이 직접 넣은 것)은 보낸 앱 필터를 통과한다
        if (sender == null) return null
        return type.reject(sender, values.any { it.equals(sender, ignoreCase = true) })
    }
}
