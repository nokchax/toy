package com.nokchax.toy.common.ledger.ingest

import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawSource
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.function.sha256
import com.nokchax.toy.common.function.trimToNull
import com.nokchax.toy.common.ledger.parse.NotificationTemplate
import com.nokchax.toy.common.ledger.parse.ReceivedAt
import com.nokchax.toy.common.ledger.query.RawMessageView
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.ZonedDateTime

@Service
class LedgerIngestService(
    private val rawMessageRepository: LedgerRawMessageRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val processor: RawMessageProcessor,
    transactionManager: PlatformTransactionManager,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}
    private val transaction = TransactionTemplate(transactionManager)

    fun ingestNotification(chatId: Long, sender: String?, body: String): IngestResult = store(chatId, sender, body, clock.now()).result

    fun addRawMessage(chatId: Long, sender: String?, body: String, receivedAt: String?): RawMessageView {
        val now = clock.now()
        val stored = store(chatId, sender, body, receivedAt?.let { parseReceivedAt(it, now) } ?: now)
        if (stored.result == IngestResult.EMPTY) throw InvalidNotificationException.empty()
        val raw = stored.rawId?.let { rawMessageRepository.findById(it).orElse(null) } ?: throw InvalidNotificationException.duplicate()
        // DB 에서 읽은 시각은 JVM 시간대라 넣은 시간대(한국)로 돌려준다
        return RawMessageView.of(raw).copy(receivedAt = raw.receivedAt.withZoneSameInstant(now.zone))
    }

    fun reprocess(chatId: Long): ReprocessResult = ReprocessResult.of(rawMessageRepository.findIdsByStatus(chatId, REPROCESS_STATUSES).map { processor.process(it) })

    fun reprocessPending(chatId: Long): Map<Long, LedgerParseStatus> = rawMessageRepository.findIdsByStatus(chatId, listOf(LedgerParseStatus.PENDING)).associateWith { processor.process(it) }

    fun restoreDismissed(chatId: Long, rawMessageId: Long): Long? {
        transaction.executeWithoutResult { reopenDismissed(chatId, rawMessageId) }
        processor.process(rawMessageId)
        return transactionRepository.findByRawMessageId(rawMessageId)?.id
    }

    private fun parseReceivedAt(text: String, now: ZonedDateTime): ZonedDateTime = ReceivedAt.parse(text, now) ?: throw InvalidNotificationException.receivedAt(text)

    private fun reopenDismissed(chatId: Long, rawMessageId: Long) {
        val raw = rawMessageRepository.findById(rawMessageId).orElse(null)?.takeIf { it.chatId == chatId } ?: throw LedgerNotFoundException.rawMessage(rawMessageId)
        if (raw.parseStatus != LedgerParseStatus.DISMISSED) throw InvalidNotificationException.notDismissed(rawMessageId, raw.parseStatus)
        raw.reopen()
    }

    private fun store(chatId: Long, sender: String?, body: String, receivedAt: ZonedDateTime): Stored {
        val text = NotificationTemplate.visible(body)
        if (text.isEmpty()) return Stored(IngestResult.EMPTY)
        if (text.length > LedgerRawMessage.BODY_LENGTH) throw InvalidNotificationException.tooLong(LedgerRawMessage.BODY_LENGTH)
        val app = sender.trimToNull()?.ellipsis(LedgerRawMessage.SENDER_LENGTH)
        val raw = saveNew(rawMessage(chatId, app, text, receivedAt)) ?: return Stored(IngestResult.DUPLICATE)
        processor.process(raw.id)
        return Stored(IngestResult.SAVED, raw.id)
    }

    private fun rawMessage(chatId: Long, app: String?, text: String, receivedAt: ZonedDateTime) = LedgerRawMessage(
        chatId = chatId,
        source = LedgerRawSource.NOTIFICATION,
        sender = app,
        body = text,
        bodyHash = "${app ?: ""}\n$text".sha256(),
        receivedAt = receivedAt,
    )

    private fun saveNew(raw: LedgerRawMessage): LedgerRawMessage? {
        if (repeated(raw)) {
            log.info { "같은 알림을 ${LedgerRawMessage.REPEAT_WINDOW.toMinutes()}분 안에 이미 받음 (앱=${raw.sender})" }
            return null
        }
        return try {
            rawMessageRepository.save(raw)
        } catch (e: DataIntegrityViolationException) {
            log.info { "같은 알림이 동시에 들어옴 (앱=${raw.sender})" }
            null
        }
    }

    private fun repeated(raw: LedgerRawMessage): Boolean = rawMessageRepository.existsByChatIdAndBodyHashAndReceivedAtGreaterThanAndReceivedAtLessThan(
        raw.chatId,
        raw.bodyHash,
        raw.receivedAt.minus(LedgerRawMessage.REPEAT_WINDOW),
        raw.receivedAt.plus(LedgerRawMessage.REPEAT_WINDOW),
    )

    private data class Stored(
        val result: IngestResult,
        val rawId: Long? = null,
    )

    companion object {
        private val REPROCESS_STATUSES = listOf(LedgerParseStatus.PENDING, LedgerParseStatus.FAILED, LedgerParseStatus.IGNORED)

        fun tooLong(body: String): Boolean = NotificationTemplate.visible(body).length > LedgerRawMessage.BODY_LENGTH
    }
}
