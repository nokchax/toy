package com.nokchax.toy.common.domain.ledger

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import java.math.BigDecimal
import java.time.ZonedDateTime

interface LedgerRawMessageRepository : JpaRepository<LedgerRawMessage, Long> {
    fun existsByChatIdAndBodyHash(chatId: Long, bodyHash: String): Boolean

    fun findAllByChatIdOrderByIdDesc(chatId: Long): List<LedgerRawMessage>

    fun findTop100ByChatIdOrderByIdDesc(chatId: Long): List<LedgerRawMessage>

    fun findTop100ByChatIdAndParseStatusOrderByIdDesc(chatId: Long, parseStatus: LedgerParseStatus): List<LedgerRawMessage>

    @Query("SELECT m.id FROM LedgerRawMessage m WHERE m.chatId = :chatId AND m.parseStatus IN :statuses ORDER BY m.id")
    fun findIdsByStatus(chatId: Long, statuses: Collection<LedgerParseStatus>): List<Long>
}

interface LedgerMerchantRepository : JpaRepository<LedgerMerchant, Long> {
    fun findByChatIdAndRawName(chatId: Long, rawName: String): LedgerMerchant?
}

interface LedgerTransactionRepository : JpaRepository<LedgerTransaction, Long> {
    fun findTop500ByChatIdAndPaidAtGreaterThanEqualOrderByPaidAtDesc(chatId: Long, since: ZonedDateTime): List<LedgerTransaction>

    fun findByRawMessageId(rawMessageId: Long): LedgerTransaction?

    /** 취소 알림의 원거래 후보: 같은 가맹점 · 금액 · 통화, 아직 취소 안 됨, 취소 시각 이전. 최근 것부터 */
    @Query(
        """
        SELECT t FROM LedgerTransaction t
         WHERE t.chatId = :chatId AND t.merchantId = :merchantId AND t.amount = :amount AND t.currency = :currency
           AND t.canceledAt IS NULL AND t.paidAt BETWEEN :from AND :to
         ORDER BY t.paidAt DESC
        """,
    )
    fun findCancelTargets(chatId: Long, merchantId: Long, amount: BigDecimal, currency: String, from: ZonedDateTime, to: ZonedDateTime): List<LedgerTransaction>
}
