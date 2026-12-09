package com.nokchax.toy.common.ledger.ingest

import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.exception.BotException

class InvalidNotificationException(message: String) : BotException(message) {
    companion object {
        fun receivedAt(text: String) = InvalidNotificationException("받은 시각은 yyyy-MM-dd HH:mm 또는 MM-dd HH:mm 이다옹: $text")

        fun tooLong(limit: Int) = InvalidNotificationException("알림이 ${limit}자를 넘는다옹")

        fun empty() = InvalidNotificationException("알림 내용이 비었다옹")

        fun duplicate() = InvalidNotificationException("같은 앱의 같은 알림을 ${LedgerRawMessage.REPEAT_WINDOW.toMinutes()}분 안에 이미 받았다옹")

        fun notDismissed(rawMessageId: Long, status: LedgerParseStatus) = InvalidNotificationException("지운 결제가 아니다옹 (원문 #$rawMessageId: $status)")
    }
}

class LedgerNotFoundException(message: String) : BotException(message) {
    companion object {
        fun rawMessage(id: Long) = LedgerNotFoundException("없는 원문이다옹: #$id")

        fun template(id: Long) = LedgerNotFoundException("없는 템플릿이다옹: #$id")

        fun proposal(id: Long) = LedgerNotFoundException("없는 템플릿 초안이다옹: #$id")
    }
}
