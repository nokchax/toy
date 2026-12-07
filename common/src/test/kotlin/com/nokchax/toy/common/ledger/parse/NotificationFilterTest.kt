package com.nokchax.toy.common.ledger.parse

import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource

class NotificationFilterTest {
    @ParameterizedTest(name = "{0} 필터, 보낸 앱 {1} → {2}")
    @MethodSource("senders")
    fun `보낸 앱 필터는 목록과 비교하고, 보낸 앱이 없는(직접 넣은) 알림은 통과시킨다`(type: LedgerNotificationFilterType, sender: String?, reason: String?) {
        assertThat(NotificationFilter(type, listOf("com.samsung.android.spay")).reject(sender)).isEqualTo(reason)
    }

    companion object {
        @JvmStatic
        fun senders(): List<Arguments> = listOf(
            arguments(LedgerNotificationFilterType.SENDER, "com.samsung.android.spay", null),
            arguments(LedgerNotificationFilterType.SENDER, "COM.SAMSUNG.ANDROID.SPAY", null),
            arguments(LedgerNotificationFilterType.SENDER, "com.other", "받는 앱이 아님 (com.other)"),
            arguments(LedgerNotificationFilterType.SENDER, null, null),
            arguments(LedgerNotificationFilterType.SENDER_EXCLUDE, "com.samsung.android.spay", "거르는 앱의 알림 (com.samsung.android.spay)"),
            arguments(LedgerNotificationFilterType.SENDER_EXCLUDE, "com.other", null),
            arguments(LedgerNotificationFilterType.SENDER_EXCLUDE, null, null),
        )
    }
}
