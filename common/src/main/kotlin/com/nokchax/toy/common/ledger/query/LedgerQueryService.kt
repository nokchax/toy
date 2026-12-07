package com.nokchax.toy.common.ledger.query

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerItemRepository
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerParseStatus
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.domain.ledger.LedgerRawMessageRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionSource
import com.nokchax.toy.common.ledger.item.ItemView
import com.nokchax.toy.common.ledger.tag.LedgerTagService
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.time.ZonedDateTime

/** 가계부 조회 (internal API · MCP 에서 원문과 결제를 확인한다) */
@Service
class LedgerQueryService(
    private val rawMessageRepository: LedgerRawMessageRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val questionRepository: LedgerQuestionRepository,
    private val itemRepository: LedgerItemRepository,
    private val tagService: LedgerTagService,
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

    /** since 이후 결제, 최근 것부터 최대 500개. 질문 상태와 답을 함께 준다 */
    fun transactions(chatId: Long, since: ZonedDateTime): List<TransactionView> {
        val transactions = transactionRepository.findTop500ByChatIdAndPaidAtGreaterThanEqualOrderByPaidAtDesc(chatId, since)
        val merchants = merchantRepository.findAllById(transactions.mapNotNull { it.merchantId }.toSet()).associateBy { it.id }
        val questions = questionRepository.findAllByTransactionIdIn(transactions.map { it.id }).associateBy { it.transactionId }
        val items = itemRepository.findAllByTransactionIdInOrderById(transactions.map { it.id }).groupBy { it.transactionId }
        val tags = tagService.namesOf(transactions.map { it.id })
        return transactions.map {
            TransactionView(
                id = it.id,
                paidAt = it.paidAt,
                amount = it.amount,
                currency = it.currency,
                amountKrw = it.amountKrw,
                fxRate = it.fxRate,
                merchant = it.merchantId?.let { id -> merchants[id]?.displayName },
                paymentMethod = it.paymentMethod,
                installmentMonths = it.installmentMonths,
                canceledAt = it.canceledAt,
                rawMessageId = it.rawMessageId,
                questionStatus = questions[it.id]?.status,
                answer = questions[it.id]?.answerText,
                source = it.source,
                category = it.category,
                items = items[it.id].orEmpty().map { item -> ItemView.of(item) },
                tags = tags[it.id].orEmpty(),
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
    /** 원화 금액. 외화면 결제일 환율로 환산한 금액 (아직 환산 전이면 null) */
    val amountKrw: BigDecimal?,
    /** 환산에 쓴 환율 (수수료 포함). 원화 결제면 null */
    val fxRate: BigDecimal?,
    val merchant: String?,
    val paymentMethod: String?,
    val installmentMonths: Int,
    val canceledAt: ZonedDateTime?,
    val rawMessageId: Long?,
    /** 질문 상태 (묻지 않은 결제면 null) */
    val questionStatus: LedgerQuestionStatus?,
    /** 질문에 한 답 원문 */
    val answer: String?,
    /** NOTIFICATION 알림 · MANUAL 수동 입력 */
    val source: LedgerTransactionSource,
    /** 대표 분류 (품목이 없으면 null) */
    val category: Category?,
    /** 답 · 수동 입력을 해석한 품목 */
    val items: List<ItemView>,
    /** 붙은 태그 이름 */
    val tags: List<String>,
)
