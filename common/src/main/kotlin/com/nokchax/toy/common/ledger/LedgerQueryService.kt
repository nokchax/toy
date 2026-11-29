package com.nokchax.toy.common.ledger

import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.time.ZonedDateTime

/** 가계부 조회 (internal API · MCP 에서 원문과 결제를 확인한다) */
@Service
class LedgerQueryService(
    private val rawMessageRepository: LedgerRawMessageRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val transactionRepository: LedgerTransactionRepository,
) {

    /** 최근 원문 100개. status 를 주면 그 상태만 */
    fun rawMessages(chatId: Long, status: LedgerParseStatus? = null): List<RawMessageView> {
        val messages = if (status == null) {
            rawMessageRepository.findTop100ByChatIdOrderByIdDesc(chatId)
        } else {
            rawMessageRepository.findTop100ByChatIdAndParseStatusOrderByIdDesc(chatId, status)
        }
        return messages.map { RawMessageView(it.id, it.receivedAt, it.sender, it.body, it.parseStatus, it.parseError) }
    }

    /** since 이후 결제, 최근 것부터 최대 500개 */
    fun transactions(chatId: Long, since: ZonedDateTime): List<TransactionView> {
        val transactions = transactionRepository.findTop500ByChatIdAndPaidAtGreaterThanEqualOrderByPaidAtDesc(chatId, since)
        val merchants = merchantRepository.findAllById(transactions.mapNotNull { it.merchantId }.toSet()).associateBy { it.id }
        return transactions.map {
            TransactionView(
                id = it.id,
                paidAt = it.paidAt,
                amount = it.amount,
                currency = it.currency,
                merchant = it.merchantId?.let { id -> merchants[id]?.displayName },
                paymentMethod = it.paymentMethod,
                installmentMonths = it.installmentMonths,
                canceledAt = it.canceledAt,
                rawMessageId = it.rawMessageId,
            )
        }
    }
}

data class RawMessageView(
    val id: Long,
    val receivedAt: ZonedDateTime,
    val sender: String?,
    val body: String,
    val parseStatus: LedgerParseStatus,
    /** 실패 사유, 또는 결제가 아니라고 본 이유 */
    val parseError: String?,
)

data class TransactionView(
    val id: Long,
    val paidAt: ZonedDateTime,
    val amount: BigDecimal,
    val currency: String,
    val merchant: String?,
    val paymentMethod: String?,
    val installmentMonths: Int,
    val canceledAt: ZonedDateTime?,
    val rawMessageId: Long?,
)
