package com.nokchax.toy.common.ledger

import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterRepository
import com.nokchax.toy.common.domain.ledger.LedgerNotificationTemplateRepository
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerRawMessage
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerRawSource
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposalRepository
import com.nokchax.toy.common.domain.ledger.LedgerTemplateProposalStatus
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.function.sha256
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.time.Clock
import java.time.DateTimeException
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

// 모든 앱에서 빈으로 뜨므로 DB 와 Clock 만 쓴다 (docs/ledger-plan.md "common 에 로직을 둘 때 지킬 것")
@Service
class LedgerIngestService(
    private val rawMessageRepository: LedgerRawMessageRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val questionService: LedgerQuestionService,
    private val orderService: LedgerOrderService,
    private val fxService: LedgerFxService,
    private val tagService: LedgerTagService,
    private val templateRepository: LedgerNotificationTemplateRepository,
    private val filterRepository: LedgerNotificationFilterRepository,
    private val proposalRepository: LedgerTemplateProposalRepository,
    transactionManager: PlatformTransactionManager,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}
    private val transaction = TransactionTemplate(transactionManager)

    fun ingestNotification(chatId: Long, sender: String?, body: String): IngestResult = store(chatId, sender, body, ZonedDateTime.now(clock)).first

    fun addRawMessage(chatId: Long, sender: String?, body: String, receivedAt: String?): RawMessageView {
        val now = ZonedDateTime.now(clock)
        val at = receivedAt?.let { parseReceivedAt(it, now) ?: botError("받은 시각은 yyyy-MM-dd HH:mm 또는 MM-dd HH:mm 이다옹: $it") } ?: now
        if (NotificationParser.INVISIBLE.replace(body, "").trim().length > LedgerRawMessage.BODY_LENGTH) botError("알림이 ${LedgerRawMessage.BODY_LENGTH}자를 넘는다옹")

        val (result, rawId) = store(chatId, sender, body, at)
        if (result == IngestResult.EMPTY) botError("알림 내용이 비었다옹")
        val raw = rawId?.let { rawMessageRepository.findById(it).orElse(null) } ?: botError("같은 앱의 같은 알림이 이미 있다옹")
        // DB 에서 읽은 시각은 JVM 시간대라 넣은 시간대로 돌려준다
        return RawMessageView(raw.id, raw.receivedAt.withZoneSameInstant(now.zone), raw.sender, raw.body, raw.parseStatus, raw.parseError)
    }

    private fun store(chatId: Long, sender: String?, body: String, receivedAt: ZonedDateTime): Pair<IngestResult, Long?> {
        val text = NotificationParser.INVISIBLE.replace(body, "").trim()
        if (text.isEmpty()) return IngestResult.EMPTY to null
        require(text.length <= LedgerRawMessage.BODY_LENGTH) { "알림이 ${LedgerRawMessage.BODY_LENGTH}자를 넘음" }

        val app = sender?.trim()?.ifEmpty { null }?.ellipsis(LedgerRawMessage.SENDER_LENGTH)
        val hash = "${app ?: ""}\n$text".sha256()
        if (rawMessageRepository.existsByChatIdAndBodyHash(chatId, hash)) {
            log.info { "같은 알림을 이미 받음 (앱=$app)" }
            return IngestResult.DUPLICATE to null
        }

        val raw = try {
            rawMessageRepository.save(LedgerRawMessage(chatId, LedgerRawSource.NOTIFICATION, app, text, hash, receivedAt))
        } catch (e: DataIntegrityViolationException) {
            // 같은 알림이 동시에 두 번 들어오면 unique 제약에 걸린다
            log.info { "같은 알림이 동시에 들어옴 (앱=$app)" }
            return IngestResult.DUPLICATE to null
        }

        process(raw.id)
        return IngestResult.SAVED to raw.id
    }

    fun reprocess(chatId: Long): ReprocessResult {
        val ids = rawMessageRepository.findIdsByStatus(chatId, REPROCESS_STATUSES)
        val statuses = ids.map { process(it) }
        return ReprocessResult(
            processed = ids.size,
            parsed = statuses.count { it == LedgerParseStatus.PARSED },
            ignored = statuses.count { it == LedgerParseStatus.IGNORED },
            failed = statuses.count { it == LedgerParseStatus.FAILED },
        )
    }

    fun reprocessPending(chatId: Long): Map<Long, LedgerParseStatus> = rawMessageRepository.findIdsByStatus(chatId, listOf(LedgerParseStatus.PENDING)).associateWith { process(it) }

    fun restoreDismissed(chatId: Long, rawMessageId: Long): Long? {
        transaction.executeWithoutResult {
            val raw = rawMessageRepository.findById(rawMessageId).orElse(null)?.takeIf { it.chatId == chatId } ?: botError("없는 원문이다옹: #$rawMessageId")
            if (raw.parseStatus != LedgerParseStatus.DISMISSED) botError("지운 결제가 아니다옹 (원문 #$rawMessageId: ${raw.parseStatus})")
            raw.reopen()
        }
        process(rawMessageId)
        return transactionRepository.findByRawMessageId(rawMessageId)?.id
    }

    // 환율 조회는 트랜잭션 밖에서 한다. 실패하면 bot 이 나중에 다시 환산한다
    private fun process(rawId: Long): LedgerParseStatus = withLogFields(LogFields.RAW_MESSAGE_ID to rawId) {
        val status = try {
            transaction.execute { apply(rawMessageRepository.findById(rawId).orElseThrow()) }
        } catch (e: Exception) {
            log.error(e) { "알림 원문 처리 중 예상 못 한 오류" }
            transaction.execute {
                rawMessageRepository.findById(rawId).orElseThrow().apply { markFailed("${e.javaClass.simpleName}: ${e.message}") }.parseStatus
            }
        }
        val payment = transactionRepository.findByRawMessageId(rawId)
        withLogFields(LogFields.TRANSACTION_ID to payment?.id) {
            log.info { "알림 원문 처리: $status${rawMessageRepository.findById(rawId).orElse(null)?.parseError?.let { " ($it)" } ?: ""}" }
            payment?.takeIf { it.amountKrw == null }?.let { fxService.convert(it.id) }
        }
        status
    }

    private fun parse(raw: LedgerRawMessage): ParseResult = NotificationParser.parse(
        raw.body,
        raw.receivedAt,
        raw.sender,
        filterRepository.findAllByOrderById().map { NotificationFilter(it.type, it.values) },
        rules(),
    )

    private fun rules(): List<TemplateRule> = templateRepository.findAllByOrderById().mapNotNull { template ->
        try {
            template.toRule()
        } catch (e: BotException) {
            log.warn { "템플릿 #${template.id} 를 읽지 못해 건너뜀: ${e.message}" }
            null
        }
    }

    private fun awaitTemplate(raw: LedgerRawMessage) {
        val proposal = proposalRepository.findByRawMessageId(raw.id)
        when (proposal?.status) {
            LedgerTemplateProposalStatus.REJECTED -> raw.markIgnored("새 형식 템플릿을 거절함 (초안 #${proposal.id})")

            LedgerTemplateProposalStatus.FAILED, LedgerTemplateProposalStatus.CLOSED, LedgerTemplateProposalStatus.APPROVED -> {
                proposalRepository.delete(proposal)
                raw.awaitTemplate(AWAIT_TEMPLATE)
            }

            else -> raw.awaitTemplate(AWAIT_TEMPLATE)
        }
    }

    private fun apply(raw: LedgerRawMessage): LedgerParseStatus {
        if (raw.parseStatus == LedgerParseStatus.PARSED) return raw.parseStatus
        applyParsed(raw)
        if (raw.parseStatus != LedgerParseStatus.PENDING) proposalRepository.findByRawMessageId(raw.id)?.takeIf { it.open }?.closed()
        return raw.parseStatus
    }

    private fun applyParsed(raw: LedgerRawMessage) {
        when (val result = parse(raw)) {
            is ParseResult.NotPayment -> raw.markIgnored(result.reason)

            is ParseResult.Failure -> raw.markFailed(result.reason)

            is ParseResult.NoTemplate -> awaitTemplate(raw)

            is ParseResult.Payment -> {
                if (result.withdrawal && !recordsWithdrawals(raw.chatId, result.merchant)) {
                    raw.markIgnored("출금 (결제로 넣는 상대가 아님: ${result.merchant})")
                    return
                }
                duplicateOf(raw, result)?.let {
                    raw.markIgnored("같은 결제 알림이 이미 있음 (결제 #${it.id}: 같은 시각 · 금액 · 결제수단)")
                    return
                }
                sameFromOtherApp(raw, result)?.let {
                    val method = result.paymentMethod?.ellipsis(LedgerTransaction.PAYMENT_METHOD_LENGTH)
                    val filled = it.paymentMethod == null && method != null
                    if (filled) it.changePaymentMethod(method)
                    raw.markIgnored("다른 앱이 알린 같은 결제 (결제 #${it.id}: 금액 · 가맹점이 같고 ${SAME_PAYMENT_WINDOW.toMinutes()}분 안${if (filled) ", 결제수단을 채움" else ""})")
                    log.info { "결제 #${it.id} 와 같은 결제라 넣지 않음${if (filled) " (결제수단 $method 채움)" else ""}" }
                    return
                }
                val merchant = merchantOf(raw.chatId, result.merchant)
                if (result.kind == PaymentKind.CANCEL) cancel(raw, merchant, result) else record(raw, merchant, result, result.amount)
                raw.markParsed()
            }
        }
    }

    // 주문내역으로 거래처를 바꾼 결제(네이버페이 → 판매처)도 찾도록 원거래 알림 원문의 가맹점과도 비교한다
    private fun cancel(raw: LedgerRawMessage, merchant: LedgerMerchant, payment: ParseResult.Payment) {
        val original = transactionRepository.findCancelTargets(
            raw.chatId,
            payment.amount,
            payment.currency,
            payment.paidAt.minusDays(CANCEL_LOOKBACK_DAYS),
            payment.paidAt,
        ).firstOrNull { it.merchantId == merchant.id || notifiedMerchant(it) == merchant.rawName }

        if (original == null) {
            log.info { "취소할 원거래를 못 찾아 음수 금액으로 넣음" }
            return record(raw, merchant, payment, payment.amount.negate())
        }

        original.cancel(payment.paidAt)
        questionService.cancelFor(original.id)
        log.info { "결제 #${original.id} 를 취소로 표시" }
    }

    private fun notifiedMerchant(transaction: LedgerTransaction): String? {
        val raw = transaction.rawMessageId?.let { rawMessageRepository.findById(it).orElse(null) } ?: return null
        val parsed = parse(raw) as? ParseResult.Payment ?: return null
        return parsed.merchant.ellipsis(LedgerMerchant.RAW_NAME_LENGTH)
    }

    // 같은 카드로 같은 분에 같은 금액을 두 번 결제하면 하나로 합쳐지는 한계가 있다 (드물다)
    private fun duplicateOf(raw: LedgerRawMessage, payment: ParseResult.Payment): LedgerTransaction? {
        if (payment.kind == PaymentKind.CANCEL) return null
        return transactionRepository.findFirstByChatIdAndSourceAndPaidAtAndAmountAndCurrencyAndPaymentMethod(
            raw.chatId,
            LedgerTransactionSource.NOTIFICATION,
            payment.paidAt,
            payment.amount,
            payment.currency,
            payment.paymentMethod?.ellipsis(LedgerTransaction.PAYMENT_METHOD_LENGTH),
        )?.takeIf { it.rawMessageId != raw.id }
    }

    // 페이 앱 알림은 결제수단이 없고 시각이 받은 시각(초 단위)이라 duplicateOf 로는 못 찾는다
    private fun sameFromOtherApp(raw: LedgerRawMessage, payment: ParseResult.Payment): LedgerTransaction? {
        if (payment.kind == PaymentKind.CANCEL) return null
        val merchant = comparable(payment.merchant)
        return transactionRepository.findAllByChatIdAndPaidAtGreaterThanEqualAndPaidAtLessThan(
            raw.chatId,
            payment.paidAt.minus(SAME_PAYMENT_WINDOW),
            payment.paidAt.plus(SAME_PAYMENT_WINDOW),
        ).filter {
            it.source == LedgerTransactionSource.NOTIFICATION &&
                it.rawMessageId != raw.id &&
                it.canceledAt == null &&
                it.amount.compareTo(payment.amount) == 0 &&
                it.currency == payment.currency &&
                (it.paymentMethod == null || payment.paymentMethod == null)
        }.firstOrNull { transaction ->
            val other = transaction.rawMessageId?.let { rawMessageRepository.findById(it).orElse(null) } ?: return@firstOrNull false
            if (other.sender == raw.sender) return@firstOrNull false
            val otherMerchant = (parse(other) as? ParseResult.Payment)?.merchant?.let { comparable(it) }
                ?: return@firstOrNull false
            merchant.isNotEmpty() && otherMerchant.isNotEmpty() && (merchant.contains(otherMerchant) || otherMerchant.contains(merchant))
        }
    }

    private fun comparable(merchant: String) = merchant.replace(Regex("\\s+"), "").lowercase()

    private fun record(raw: LedgerRawMessage, merchant: LedgerMerchant, payment: ParseResult.Payment, amount: BigDecimal) {
        if (transactionRepository.findByRawMessageId(raw.id) != null) return
        val transaction = transactionRepository.save(
            LedgerTransaction(
                chatId = raw.chatId,
                rawMessageId = raw.id,
                merchantId = merchant.id,
                source = LedgerTransactionSource.NOTIFICATION,
                paidAt = payment.paidAt,
                amount = amount,
                currency = payment.currency,
                paymentMethod = payment.paymentMethod?.ellipsis(LedgerTransaction.PAYMENT_METHOD_LENGTH),
                installmentMonths = payment.installmentMonths,
            ),
        )
        merchant.category?.let { transaction.categorize(it) }
        orderService.scheduleFor(transaction)
        tagService.autoTag(transaction)
        questionService.createFor(transaction, merchant, ZonedDateTime.now(clock))
    }

    private fun recordsWithdrawals(chatId: Long, counterparty: String): Boolean = merchantRepository.findByChatIdAndRawName(chatId, counterparty.ellipsis(LedgerMerchant.RAW_NAME_LENGTH))?.recordWithdrawals == true

    private fun merchantOf(chatId: Long, name: String): LedgerMerchant {
        val rawName = name.ellipsis(LedgerMerchant.RAW_NAME_LENGTH)
        return merchantRepository.findByChatIdAndRawName(chatId, rawName)
            ?: merchantRepository.save(LedgerMerchant(chatId, rawName, rawName.ellipsis(LedgerMerchant.DISPLAY_NAME_LENGTH)))
    }

    companion object {
        const val AWAIT_TEMPLATE = "맞는 템플릿이 없음 (새 형식, 템플릿 승인 대기)"
        private val REPROCESS_STATUSES = listOf(LedgerParseStatus.PENDING, LedgerParseStatus.FAILED, LedgerParseStatus.IGNORED)
        private const val CANCEL_LOOKBACK_DAYS = 60L

        // 페이 앱 알림보다 카드 문자가 몇 분 늦게 오기도 한다
        private val SAME_PAYMENT_WINDOW: Duration = Duration.ofMinutes(10)

        private val FULL_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        private val SHORT_TIME = Regex("""(\d{1,2})[-/.](\d{1,2})\s+(\d{1,2}):(\d{2})""")

        fun parseReceivedAt(text: String, now: ZonedDateTime): ZonedDateTime? {
            val trimmed = text.trim()
            return try {
                LocalDateTime.parse(trimmed, FULL_TIME).atZone(now.zone)
            } catch (_: DateTimeParseException) {
                val (month, day, hour, minute) = SHORT_TIME.matchEntire(trimmed)?.destructured ?: return null
                try {
                    val thisYear = ZonedDateTime.of(now.year, month.toInt(), day.toInt(), hour.toInt(), minute.toInt(), 0, 0, now.zone)
                    if (thisYear.isAfter(now)) thisYear.minusYears(1) else thisYear
                } catch (_: DateTimeException) {
                    null
                }
            }
        }
    }
}

enum class IngestResult {
    SAVED,
    DUPLICATE,
    EMPTY,
}

data class ReprocessResult(
    val processed: Int,
    val parsed: Int,
    val ignored: Int,
    val failed: Int,
)
