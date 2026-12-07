package com.nokchax.toy.common.ledger.parse

import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterType

/** 템플릿 앞의 필터 하나 (DB 의 ledger_notification_filters 를 읽은 것) */
data class NotificationFilter(
    val type: LedgerNotificationFilterType,
    val values: List<String>,
) {
    /** 걸리면 이유, 통과하면 null. 보낸 앱이 없는 알림(직접 넣은 것)은 보낸 앱 필터를 통과한다 */
    fun reject(sender: String?): String? {
        if (sender == null) return null
        return type.reject(sender, values.any { it.equals(sender, ignoreCase = true) })
    }
}
