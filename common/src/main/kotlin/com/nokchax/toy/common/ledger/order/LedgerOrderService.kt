package com.nokchax.toy.common.ledger.order

import com.nokchax.toy.common.domain.ledger.LedgerMerchant
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerOrder
import com.nokchax.toy.common.domain.ledger.LedgerOrderRepository
import com.nokchax.toy.common.domain.ledger.LedgerOrderSource
import com.nokchax.toy.common.domain.ledger.LedgerQuestionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.findOrCreate
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.function.trimToNull
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Duration
import java.time.ZonedDateTime

@ConfigurationProperties("toy.ledger.order")
data class LedgerOrderProperties(
    val questionDelay: Duration = Duration.ofMinutes(3),
    val lookupDelays: List<Duration> = listOf(Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(30)),
    val matchWindow: Duration = Duration.ofMinutes(3),
)

@Service
class LedgerOrderService(
    private val transactionRepository: LedgerTransactionRepository,
    private val orderRepository: LedgerOrderRepository,
    private val questionRepository: LedgerQuestionRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val properties: LedgerOrderProperties,
) {
    private val log = KotlinLogging.logger {}

    fun scheduleFor(transaction: LedgerTransaction) {
        if (transaction.currency != LedgerTransaction.KRW || !transaction.spending) return
        properties.lookupDelays.firstOrNull()?.let { transaction.scheduleOrderLookup(transaction.paidAt.plus(it)) }
    }

    @Transactional(readOnly = true)
    fun due(chatId: Long, now: ZonedDateTime): List<OrderLookup> = transactionRepository
        .findTop20ByChatIdAndOrderLookupAtLessThanEqualAndCanceledAtIsNullOrderByOrderLookupAt(chatId, now)
        .map { OrderLookup(it.id, it.chatId, it.amount, it.paidAt) }

    @Transactional(readOnly = true)
    fun unused(chatId: Long, orders: List<CollectedOrder>): List<CollectedOrder> {
        val used = orders.groupBy { it.source }
            .flatMap { (source, list) -> orderRepository.findUsedExternalIds(chatId, source, list.map { it.externalId }).map { source to it } }
            .toSet()
        return orders.filterNot { (it.source to it.externalId) in used }
    }

    fun match(lookup: OrderLookup, orders: List<CollectedOrder>): CollectedOrder? = orders
        .filter { it.amount.compareTo(lookup.amount) == 0 }
        .map { it to Duration.between(lookup.paidAt, it.paidAt).abs() }
        .filter { (_, gap) -> gap <= properties.matchWindow }
        .minByOrNull { (_, gap) -> gap }
        ?.first

    @Transactional
    fun found(lookup: OrderLookup, order: CollectedOrder, now: ZonedDateTime) {
        val transaction = transactionOf(lookup) ?: return
        transaction.orderFound()
        if (orderRepository.findByTransactionId(transaction.id) != null) return
        orderRepository.save(order.toEntity(transaction))
        order.merchant.trimToNull()?.let { transaction.changeMerchant(merchantRepository.findOrCreate(transaction.chatId, it).id) }
        val question = questionRepository.findByTransactionId(transaction.id)?.takeIf { it.open }
        question?.answer(order.summary, now)
        log.info { "주문내역과 맞춤 (${order.source} ${order.externalId}) → ${if (question != null) "질문 #${question.id} 의 답으로 담" else "답할 질문 없음"}" }
    }

    @Transactional
    fun missed(lookup: OrderLookup, now: ZonedDateTime) {
        val transaction = transactionOf(lookup) ?: return
        val next = nextLookupAt(transaction, now)
        transaction.orderLookupMissed(next)
        log.info { "주문내역에서 못 찾음 (${transaction.orderLookupAttempts}번째) → ${next?.let { "다음: $it" } ?: "그만 찾음 (질문으로)"}" }
    }

    private fun nextLookupAt(transaction: LedgerTransaction, now: ZonedDateTime): ZonedDateTime? {
        val delay = properties.lookupDelays.getOrNull(transaction.orderLookupAttempts + 1) ?: return null
        return maxOf(transaction.paidAt.plus(delay), now.plusMinutes(1))
    }

    private fun transactionOf(lookup: OrderLookup): LedgerTransaction? = transactionRepository.findById(lookup.transactionId).orElse(null)
        ?: null.also { log.warn { "주문내역을 맞추는 사이 결제가 지워져 건너뜀 (결제 #${lookup.transactionId})" } }
}

data class OrderLookup(
    val transactionId: Long,
    val chatId: Long,
    val amount: BigDecimal,
    val paidAt: ZonedDateTime,
)

data class CollectedOrder(
    val source: LedgerOrderSource,
    val externalId: String,
    val merchant: String,
    val amount: BigDecimal,
    val paidAt: ZonedDateTime,
    val summary: String,
) {
    fun toEntity(transaction: LedgerTransaction) = LedgerOrder(
        chatId = transaction.chatId,
        source = source,
        externalId = externalId,
        merchantName = merchant,
        summary = summary,
        amount = amount,
        paidAt = paidAt,
        transactionId = transaction.id,
    )
}
