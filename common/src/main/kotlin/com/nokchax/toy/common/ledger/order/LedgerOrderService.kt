package com.nokchax.toy.common.ledger.order

import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerOrder
import com.nokchax.toy.common.domain.ledger.LedgerOrderRepository
import com.nokchax.toy.common.domain.ledger.LedgerOrderSource
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.function.ellipsis
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Duration
import java.time.ZonedDateTime

@ConfigurationProperties("toy.ledger.order")
data class LedgerOrderProperties(
    /** 결제 뒤 질문을 보내기까지 기다리는 시간. 그 사이 주문내역에서 품목을 찾으면 묻지 않는다 */
    val questionDelay: Duration = Duration.ofMinutes(3),
    /** 결제 시각부터 주문내역을 찾아보는 때. 다 해 보고 못 찾으면 그만 (질문으로 넘어간다) */
    val lookupDelays: List<Duration> = listOf(Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(30)),
    /** 카드 알림 시각과 주문내역 결제 시각의 차이가 이 안이면 같은 결제로 본다 (금액도 같아야 한다) */
    val matchWindow: Duration = Duration.ofMinutes(3),
)

/**
 * 주문내역 맞추기 (7단계). 주문내역을 읽는 일(브라우저)은 crawler 가 하고, 여기는 대상 고르기 · 맞추기 · 저장만 한다.
 * 맞추면 그 주문의 품목 요약을 질문의 답으로 단다. 품목 · 분류로 바꾸는 건 글 답과 같이 bot 의 해석 작업이 한다.
 */
@Service
class LedgerOrderService(
    private val transactionRepository: LedgerTransactionRepository,
    private val orderRepository: LedgerOrderRepository,
    private val questionRepository: LedgerQuestionRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val properties: LedgerOrderProperties,
) {
    private val log = KotlinLogging.logger {}

    /** 새 결제: 알림으로 들어온 원화 승인이면 주문내역 찾기를 예약한다 */
    fun scheduleFor(transaction: LedgerTransaction) {
        if (transaction.currency != LedgerTransaction.KRW || transaction.amount.signum() <= 0) return
        properties.lookupDelays.firstOrNull()?.let { transaction.scheduleOrderLookup(transaction.paidAt.plus(it)) }
    }

    /** 주문내역을 찾아볼 차례인 결제 */
    @Transactional(readOnly = true)
    fun due(chatId: Long, now: ZonedDateTime): List<OrderLookup> = transactionRepository
        .findTop20ByChatIdAndOrderLookupAtLessThanEqualAndCanceledAtIsNullOrderByOrderLookupAt(chatId, now)
        .map { OrderLookup(it.id, it.chatId, it.amount, it.paidAt) }

    /** 가져온 주문 중 아직 어느 결제와도 맞추지 않은 것 */
    @Transactional(readOnly = true)
    fun unused(chatId: Long, orders: List<CollectedOrder>): List<CollectedOrder> {
        val used = orders.groupBy { it.source }
            .flatMap { (source, list) -> orderRepository.findUsedExternalIds(chatId, source, list.map { it.externalId }).map { source to it } }
            .toSet()
        return orders.filterNot { (it.source to it.externalId) in used }
    }

    /** 금액이 같고 시각 차이가 matchWindow 안인 주문 중 가장 가까운 것 */
    fun match(lookup: OrderLookup, orders: List<CollectedOrder>): CollectedOrder? = orders
        .filter { it.amount.compareTo(lookup.amount) == 0 }
        .map { it to Duration.between(lookup.paidAt, it.paidAt).abs() }
        .filter { (_, gap) -> gap <= properties.matchWindow }
        .minByOrNull { (_, gap) -> gap }
        ?.first

    /**
     * 맞춘 주문을 저장하고, 아직 답하지 않은 질문이면 품목 요약을 답으로 단다.
     * 보내기 전이면 질문은 나가지 않고, 이미 보냈으면 해석 작업이 질문 메시지를 품목으로 바꾼다.
     */
    @Transactional
    fun found(lookup: OrderLookup, order: CollectedOrder, now: ZonedDateTime) {
        val transaction = transactionRepository.findById(lookup.transactionId).orElseThrow()
        transaction.orderFound()
        if (orderRepository.findByTransactionId(transaction.id) != null) return
        orderRepository.save(
            LedgerOrder(
                chatId = transaction.chatId,
                source = order.source,
                externalId = order.externalId,
                merchantName = order.merchant,
                summary = order.summary,
                amount = order.amount,
                paidAt = order.paidAt,
                transactionId = transaction.id,
            ),
        )
        // 카드 알림의 가맹점("네이버페이")보다 주문내역의 판매처가 실제 거래처다
        order.merchant.trim().ifEmpty { null }?.let { transaction.changeMerchant(merchantOf(transaction.chatId, it).id) }
        val question = questionRepository.findByTransactionId(transaction.id)?.takeIf { it.open }
        question?.answer(order.summary, now)
        log.info { "주문내역과 맞춤 (${order.source} ${order.externalId}) → ${if (question != null) "질문 #${question.id} 의 답으로 담" else "답할 질문 없음"}" }
    }

    private fun merchantOf(chatId: Long, name: String): LedgerMerchant {
        val rawName = name.ellipsis(LedgerMerchant.RAW_NAME_LENGTH)
        return merchantRepository.findByChatIdAndRawName(chatId, rawName)
            ?: merchantRepository.save(LedgerMerchant(chatId, rawName, rawName.ellipsis(LedgerMerchant.DISPLAY_NAME_LENGTH)))
    }

    /** 이번에 못 찾음: 다음 때를 잡거나, 다 해 봤으면 그만 */
    @Transactional
    fun missed(lookup: OrderLookup, now: ZonedDateTime) {
        val transaction = transactionRepository.findById(lookup.transactionId).orElseThrow()
        val next = properties.lookupDelays.getOrNull(transaction.orderLookupAttempts + 1)?.let { maxOf(transaction.paidAt.plus(it), now.plusMinutes(1)) }
        transaction.orderLookupMissed(next)
        log.info { "주문내역에서 못 찾음 (${transaction.orderLookupAttempts}번째) → ${next?.let { "다음: $it" } ?: "그만 찾음 (질문으로)"}" }
    }
}

/** 주문내역을 찾을 결제 */
data class OrderLookup(
    val transactionId: Long,
    val chatId: Long,
    val amount: BigDecimal,
    val paidAt: ZonedDateTime,
)

/** 출처에서 가져온 주문 하나. summary 는 질문의 답으로 다는 품목 요약 */
data class CollectedOrder(
    val source: LedgerOrderSource,
    val externalId: String,
    val merchant: String,
    val amount: BigDecimal,
    val paidAt: ZonedDateTime,
    val summary: String,
)
