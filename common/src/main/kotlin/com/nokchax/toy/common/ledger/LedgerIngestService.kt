package com.nokchax.toy.common.ledger

import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawSource
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.function.sha256
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.ZonedDateTime

/**
 * 결제 알림 수신: 원문 저장 (→ 다음 단계에서 파싱 → 결제 · 질문 생성).
 * 지금은 원문만 PENDING 으로 저장한다. 실제 알림 원문이 쌓이면 그걸 보고 파서를 만든다.
 * 모든 앱에서 빈으로 뜨므로 DB 와 Clock 만 쓴다 (docs/ledger-plan.md "common 에 로직을 둘 때 지킬 것").
 */
@Service
class LedgerIngestService(
    private val rawMessageRepository: LedgerRawMessageRepository,
    private val clock: Clock,
) {

    fun ingestNotification(chatId: Long, sender: String?, body: String): IngestResult {
        val text = body.trim()
        if (text.isEmpty()) return IngestResult.EMPTY
        require(text.length <= LedgerRawMessage.BODY_LENGTH) { "알림이 ${LedgerRawMessage.BODY_LENGTH}자를 넘음" }

        val app = sender?.trim()?.ifEmpty { null }?.ellipsis(LedgerRawMessage.SENDER_LENGTH)
        val hash = "${app ?: ""}\n$text".sha256()
        if (rawMessageRepository.existsByChatIdAndBodyHash(chatId, hash)) return IngestResult.DUPLICATE

        return try {
            rawMessageRepository.save(LedgerRawMessage(chatId, LedgerRawSource.NOTIFICATION, app, text, hash, ZonedDateTime.now(clock)))
            IngestResult.SAVED
        } catch (e: DataIntegrityViolationException) {
            // 같은 알림이 동시에 두 번 들어온 경우 (unique 제약)
            IngestResult.DUPLICATE
        }
    }
}

enum class IngestResult {
    SAVED,
    DUPLICATE,
    EMPTY,
}
