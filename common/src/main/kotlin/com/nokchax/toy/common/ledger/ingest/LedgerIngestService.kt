package com.nokchax.toy.common.ledger.ingest

import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawSource
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposalRepository
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposalStatus
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.function.now
import com.nokchax.toy.common.function.sha256
import com.nokchax.toy.common.function.trimToNull
import com.nokchax.toy.common.ledger.fx.LedgerFxService
import com.nokchax.toy.common.ledger.parse.NotificationTemplate
import com.nokchax.toy.common.ledger.parse.ParseResult
import com.nokchax.toy.common.ledger.parse.ReceivedAt
import com.nokchax.toy.common.ledger.query.RawMessageView
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.withLogFields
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
    private val proposalRepository: LedgerTemplateProposalRepository,
    private val reader: NotificationReader,
    private val samePaymentFinder: SamePaymentFinder,
    private val recorder: PaymentRecorder,
    private val fxService: LedgerFxService,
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

    fun reprocess(chatId: Long): ReprocessResult = ReprocessResult.of(rawMessageRepository.findIdsByStatus(chatId, REPROCESS_STATUSES).map { process(it) })

    fun reprocessPending(chatId: Long): Map<Long, LedgerParseStatus> = rawMessageRepository.findIdsByStatus(chatId, listOf(LedgerParseStatus.PENDING)).associateWith { process(it) }

    fun restoreDismissed(chatId: Long, rawMessageId: Long): Long? {
        transaction.executeWithoutResult { reopenDismissed(chatId, rawMessageId) }
        process(rawMessageId)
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
        process(raw.id)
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

    private fun process(rawId: Long): LedgerParseStatus = withLogFields(LogFields.RAW_MESSAGE_ID to rawId) {
        val status = applySafely(rawId)
        afterProcess(rawId, status)
        status
    }

    private fun applySafely(rawId: Long): LedgerParseStatus = try {
        transaction.execute { apply(rawMessageRepository.findById(rawId).orElseThrow()) }
    } catch (e: Exception) {
        log.error(e) { "알림 원문 처리 중 예상 못 한 오류" }
        transaction.execute { rawMessageRepository.findById(rawId).orElseThrow().apply { markFailed("${e.javaClass.simpleName}: ${e.message}") }.parseStatus }
    }

    private fun afterProcess(rawId: Long, status: LedgerParseStatus) {
        val payment = transactionRepository.findByRawMessageId(rawId)
        withLogFields(LogFields.TRANSACTION_ID to payment?.id) {
            log.info { "알림 원문 처리: $status${rawMessageRepository.findById(rawId).orElse(null)?.parseError?.let { " ($it)" } ?: ""}" }
            payment?.takeIf { it.amountKrw == null }?.let { fxService.convert(it.id) }
        }
    }

    private fun apply(raw: LedgerRawMessage): LedgerParseStatus {
        if (raw.parseStatus == LedgerParseStatus.PARSED) return raw.parseStatus
        applyParsed(raw)
        closeProposalIfProcessed(raw)
        return raw.parseStatus
    }

    private fun applyParsed(raw: LedgerRawMessage) = when (val result = reader.read(raw)) {
        is ParseResult.NotPayment -> raw.markIgnored(result.reason)
        is ParseResult.Failure -> raw.markFailed(result.reason)
        is ParseResult.NoTemplate -> awaitTemplate(raw)
        is ParseResult.Payment -> applyPayment(raw, result)
    }

    private fun closeProposalIfProcessed(raw: LedgerRawMessage) {
        if (raw.parseStatus == LedgerParseStatus.PENDING) return
        proposalRepository.findByRawMessageId(raw.id)?.takeIf { it.open }?.closed()
    }

    private fun awaitTemplate(raw: LedgerRawMessage) {
        val proposal = proposalRepository.findByRawMessageId(raw.id)
        if (proposal?.status == LedgerTemplateProposalStatus.REJECTED) return raw.markIgnored("새 형식 템플릿을 거절함 (초안 #${proposal.id})")
        proposal?.takeIf { it.status.redraftable }?.let { proposalRepository.delete(it) }
        raw.awaitTemplate(AWAIT_TEMPLATE)
    }

    private fun applyPayment(raw: LedgerRawMessage, payment: ParseResult.Payment) {
        skipReason(raw, payment)?.let { return raw.markIgnored(it) }
        recorder.record(raw, payment)
        raw.markParsed()
    }

    private fun skipReason(raw: LedgerRawMessage, payment: ParseResult.Payment): String? = listOf<() -> String?>(
        { unrecordedWithdrawal(raw, payment) },
        { duplicate(raw, payment) },
        { mergedIntoOtherApp(raw, payment) },
    ).firstNotNullOfOrNull { it() }

    private fun unrecordedWithdrawal(raw: LedgerRawMessage, payment: ParseResult.Payment): String? {
        if (!payment.withdrawal || recorder.recordsWithdrawals(raw.chatId, payment.merchant)) return null
        return "출금 (결제로 넣는 상대가 아님: ${payment.merchant})"
    }

    private fun duplicate(raw: LedgerRawMessage, payment: ParseResult.Payment): String? = samePaymentFinder.duplicateOf(raw, payment)?.let { "같은 결제 알림이 이미 있음 (결제 #${it.id}: 같은 시각 · 금액 · 결제수단 · 가맹점)" }

    private fun mergedIntoOtherApp(raw: LedgerRawMessage, payment: ParseResult.Payment): String? {
        val same = samePaymentFinder.sameFromOtherApp(raw, payment) ?: return null
        val method = payment.paymentMethod?.ellipsis(LedgerTransaction.PAYMENT_METHOD_LENGTH)
        val filled = same.paymentMethod == null && method != null
        if (filled) same.changePaymentMethod(method)
        log.info { "결제 #${same.id} 와 같은 결제라 넣지 않음${if (filled) " (결제수단 $method 채움)" else ""}" }
        return "다른 앱이 알린 같은 결제 (결제 #${same.id}: 금액 · 가맹점이 같고 ${SamePaymentFinder.SAME_PAYMENT_WINDOW.toMinutes()}분 안${if (filled) ", 결제수단을 채움" else ""})"
    }

    private data class Stored(
        val result: IngestResult,
        val rawId: Long? = null,
    )

    companion object {
        const val AWAIT_TEMPLATE = "맞는 템플릿이 없음 (새 형식, 템플릿 승인 대기)"
        private val REPROCESS_STATUSES = listOf(LedgerParseStatus.PENDING, LedgerParseStatus.FAILED, LedgerParseStatus.IGNORED)

        fun tooLong(body: String): Boolean = NotificationTemplate.visible(body).length > LedgerRawMessage.BODY_LENGTH
    }
}
