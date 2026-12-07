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
import com.nokchax.toy.common.function.sha256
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

/**
 * 결제 알림 수신: 원문 저장 → 파싱 → 가맹점 · 결제 · 질문 생성 (취소면 원거래에 취소 시각, 질문은 닫음).
 * 원문 저장과 파싱은 트랜잭션을 나눈다. 파싱이 실패해도 원문은 남고 FAILED 가 된다.
 * 모든 앱에서 빈으로 뜨므로 DB 와 Clock 만 쓴다 (docs/ledger-plan.md "common 에 로직을 둘 때 지킬 것").
 */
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

    fun ingestNotification(chatId: Long, sender: String?, body: String): IngestResult = store(chatId, sender, body, ZonedDateTime.now(clock)).result

    /**
     * 폰이 보내지 못한 알림을 사람이 옮겨 적어 넣는다. 처리는 폰 알림과 같다 (결제 알림이면 결제가 되고, 아니면 IGNORED 로 원문만 남는다).
     * receivedAt: 받은 시각 "yyyy-MM-dd HH:mm" 또는 "MM-dd HH:mm" (올해. 미래면 작년). 없으면 지금
     */
    fun addRawMessage(chatId: Long, sender: String?, body: String, receivedAt: String?): RawMessageView {
        val now = ZonedDateTime.now(clock)
        val at = receivedAt?.let { ReceivedAt.parse(it, now) ?: throw InvalidNotificationException.receivedAt(it) } ?: now
        val stored = store(chatId, sender, body, at)
        if (stored.result == IngestResult.EMPTY) throw InvalidNotificationException.empty()
        val raw = stored.rawId?.let { rawMessageRepository.findById(it).orElse(null) } ?: throw InvalidNotificationException.duplicate()
        // DB 에서 읽은 시각은 JVM 시간대라 넣은 시간대(한국)로 돌려준다
        return RawMessageView(raw.id, raw.receivedAt.withZoneSameInstant(now.zone), raw.sender, raw.body, raw.parseStatus, raw.parseError)
    }

    /**
     * 결제로 만들지 못한 원문(PENDING · FAILED · IGNORED)을 다시 처리한다. 파서를 고친 뒤 부른다.
     * PARSED 는 건드리지 않는다 (이미 결제가 있다).
     */
    fun reprocess(chatId: Long): ReprocessResult = ReprocessResult.of(rawMessageRepository.findIdsByStatus(chatId, REPROCESS_STATUSES).map { process(it) })

    /** 새 템플릿을 승인한 뒤: 템플릿을 기다리던(PENDING) 원문을 다시 처리한다. 원문 id → 처리 뒤 상태 */
    fun reprocessPending(chatId: Long): Map<Long, LedgerParseStatus> = rawMessageRepository.findIdsByStatus(chatId, listOf(LedgerParseStatus.PENDING)).associateWith { process(it) }

    /** 사람이 지운(DISMISSED) 원문을 다시 처리해 결제를 되살린다. 되살린 결제 id (지금 파서로 결제가 안 되면 null). 질문도 다시 나간다 */
    fun restoreDismissed(chatId: Long, rawMessageId: Long): Long? {
        transaction.executeWithoutResult { reopenDismissed(chatId, rawMessageId) }
        process(rawMessageId)
        return transactionRepository.findByRawMessageId(rawMessageId)?.id
    }

    private fun reopenDismissed(chatId: Long, rawMessageId: Long) {
        val raw = rawMessageRepository.findById(rawMessageId).orElse(null)?.takeIf { it.chatId == chatId } ?: throw LedgerNotFoundException.rawMessage(rawMessageId)
        if (raw.parseStatus != LedgerParseStatus.DISMISSED) throw InvalidNotificationException.notDismissed(rawMessageId, raw.parseStatus)
        raw.reopen()
    }

    /** 원문을 저장하고 처리한다. 결과와 저장한 원문 id (비었거나 같은 알림이 있으면 null) */
    private fun store(chatId: Long, sender: String?, body: String, receivedAt: ZonedDateTime): Stored {
        val text = NotificationTemplate.visible(body)
        if (text.isEmpty()) return Stored(IngestResult.EMPTY)
        if (text.length > LedgerRawMessage.BODY_LENGTH) throw InvalidNotificationException.tooLong(LedgerRawMessage.BODY_LENGTH)
        val app = sender?.trim()?.ifEmpty { null }?.ellipsis(LedgerRawMessage.SENDER_LENGTH)
        val raw = saveNew(LedgerRawMessage(chatId, LedgerRawSource.NOTIFICATION, app, text, "${app ?: ""}\n$text".sha256(), receivedAt)) ?: return Stored(IngestResult.DUPLICATE)
        process(raw.id)
        return Stored(IngestResult.SAVED, raw.id)
    }

    private fun saveNew(raw: LedgerRawMessage): LedgerRawMessage? {
        if (rawMessageRepository.existsByChatIdAndBodyHash(raw.chatId, raw.bodyHash)) {
            log.info { "같은 알림을 이미 받음 (앱=${raw.sender})" }
            return null
        }
        return try {
            rawMessageRepository.save(raw)
        } catch (e: DataIntegrityViolationException) {
            // 같은 알림이 동시에 두 번 들어온 경우 (unique 제약)
            log.info { "같은 알림이 동시에 들어옴 (앱=${raw.sender})" }
            null
        }
    }

    /**
     * 원문 하나를 파싱해서 결제를 만든다. 예상 못 한 오류도 FAILED 로 남긴다.
     * 외화 결제면 커밋한 뒤 바로 원화로 환산한다 (환율 조회는 트랜잭션 밖. 실패하면 bot 이 나중에 다시).
     */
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
        // 묻고 있던 새 형식 초안은, 다른 템플릿으로 처리됐으면 닫는다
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

    /**
     * 맞는 템플릿이 없는 새 형식: PENDING 으로 두고 bot 이 초안을 만들어 묻기를 기다린다.
     * 사람이 거절한 형식이면 IGNORED. 초안이 원문과 안 맞았던(FAILED) 것은 다시 처리할 때 초안을 새로 만들게 지운다
     */
    private fun awaitTemplate(raw: LedgerRawMessage) {
        val proposal = proposalRepository.findByRawMessageId(raw.id)
        if (proposal?.status == LedgerTemplateProposalStatus.REJECTED) return raw.markIgnored("새 형식 템플릿을 거절함 (초안 #${proposal.id})")
        // 승인 · 처리됐던 형식인데 템플릿을 지웠거나, 초안이 안 맞았던 것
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

    private fun duplicate(raw: LedgerRawMessage, payment: ParseResult.Payment): String? = samePaymentFinder.duplicateOf(raw, payment)?.let { "같은 결제 알림이 이미 있음 (결제 #${it.id}: 같은 시각 · 금액 · 결제수단)" }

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

        /** 원문이 저장할 수 있는 길이(보이지 않는 글자 · 앞뒤 공백을 뺀 [LedgerRawMessage.BODY_LENGTH] 자)를 넘는지. 웹훅도 이 기준으로 413 을 낸다 */
        fun tooLong(body: String): Boolean = NotificationTemplate.visible(body).length > LedgerRawMessage.BODY_LENGTH
    }
}
