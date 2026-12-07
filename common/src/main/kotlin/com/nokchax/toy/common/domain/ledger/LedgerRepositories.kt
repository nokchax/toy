package com.nokchax.toy.common.domain.ledger

import org.springframework.data.domain.Limit
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZonedDateTime

interface LedgerRawMessageRepository : JpaRepository<LedgerRawMessage, Long> {
    fun existsByChatIdAndBodyHash(chatId: Long, bodyHash: String): Boolean

    fun findAllByChatIdOrderByIdDesc(chatId: Long): List<LedgerRawMessage>

    fun findTop100ByChatIdOrderByIdDesc(chatId: Long): List<LedgerRawMessage>

    fun findTop100ByChatIdAndParseStatusOrderByIdDesc(chatId: Long, parseStatus: LedgerParseStatus): List<LedgerRawMessage>

    @Query("SELECT m.id FROM LedgerRawMessage m WHERE m.chatId = :chatId AND m.parseStatus IN :statuses ORDER BY m.id")
    fun findIdsByStatus(chatId: Long, statuses: Collection<LedgerParseStatus>): List<Long>

    @Query(
        """
        SELECT m FROM LedgerRawMessage m
        WHERE m.parseStatus = com.nokchax.toy.common.domain.ledger.LedgerParseStatus.PENDING
          AND NOT EXISTS (SELECT p.id FROM LedgerTemplateProposal p WHERE p.rawMessageId = m.id)
        ORDER BY m.id
        """,
    )
    fun findDraftTargets(limit: Limit): List<LedgerRawMessage>
}

interface LedgerMerchantRepository : JpaRepository<LedgerMerchant, Long> {
    fun findByChatIdAndRawName(chatId: Long, rawName: String): LedgerMerchant?

    fun findAllByChatIdAndRecordWithdrawalsOrderById(chatId: Long, recordWithdrawals: Boolean): List<LedgerMerchant>

    @Query(
        """
        SELECT DISTINCT m FROM LedgerMerchant m, LedgerTransaction t
         WHERE t.merchantId = m.id AND m.categoryMajor IS NULL AND m.categoryGuessedAt IS NULL
           AND t.categoryMajor IS NULL AND t.canceledAt IS NULL
           AND NOT EXISTS (
               SELECT q.id FROM LedgerQuestion q WHERE q.transactionId = t.id
                  AND q.status IN (com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus.WAITING,
                                   com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus.ASKED,
                                   com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus.ANSWERED))
         ORDER BY m.id
        """,
    )
    fun findGuessTargets(limit: Limit): List<LedgerMerchant>

    @Modifying
    @Query(
        """
        UPDATE LedgerMerchant m SET m.categoryMajor = :toMajor, m.categoryMinor = :toMinor
         WHERE m.chatId = :chatId AND m.categoryMajor = :major AND (:minor IS NULL OR m.categoryMinor = :minor)
        """,
    )
    fun moveCategory(chatId: Long, major: String, minor: String?, toMajor: String, toMinor: String?): Int
}

interface LedgerTransactionRepository : JpaRepository<LedgerTransaction, Long> {
    fun findTop500ByChatIdAndPaidAtGreaterThanEqualOrderByPaidAtDesc(chatId: Long, since: ZonedDateTime): List<LedgerTransaction>

    fun findByRawMessageId(rawMessageId: Long): LedgerTransaction?

    // paymentMethod 가 null 이면 결제수단이 없는 결제와 맞춘다
    fun findFirstByChatIdAndSourceAndPaidAtAndAmountAndCurrencyAndPaymentMethod(
        chatId: Long,
        source: LedgerTransactionSource,
        paidAt: ZonedDateTime,
        amount: BigDecimal,
        currency: String,
        paymentMethod: String?,
    ): LedgerTransaction?

    fun findAllByChatIdAndPaidAtGreaterThanEqualAndPaidAtLessThan(chatId: Long, from: ZonedDateTime, to: ZonedDateTime): List<LedgerTransaction>

    fun findTop20ByMerchantIdAndAmountAndCurrencyAndCanceledAtIsNullAndIdNotOrderByPaidAtDesc(
        merchantId: Long,
        amount: BigDecimal,
        currency: String,
        id: Long,
    ): List<LedgerTransaction>

    fun findAllByMerchantIdAndCategoryMajorIsNullAndCanceledAtIsNull(merchantId: Long): List<LedgerTransaction>

    @Query("SELECT DISTINCT t.chatId FROM LedgerTransaction t WHERE t.paidAt >= :from AND t.paidAt < :to")
    fun findChatIdsPaidBetween(from: ZonedDateTime, to: ZonedDateTime): List<Long>

    fun findTop20ByChatIdAndOrderLookupAtLessThanEqualAndCanceledAtIsNullOrderByOrderLookupAt(chatId: Long, now: ZonedDateTime): List<LedgerTransaction>

    fun findTop50ByAmountKrwIsNullOrderById(): List<LedgerTransaction>

    // 가맹점은 주문내역으로 바뀌었을 수 있어서 여기서 거르지 않는다
    @Query(
        """
        SELECT t FROM LedgerTransaction t
         WHERE t.chatId = :chatId AND t.amount = :amount AND t.currency = :currency
           AND t.canceledAt IS NULL AND t.paidAt BETWEEN :from AND :to
         ORDER BY t.paidAt DESC
        """,
    )
    fun findCancelTargets(chatId: Long, amount: BigDecimal, currency: String, from: ZonedDateTime, to: ZonedDateTime): List<LedgerTransaction>

    @Modifying
    @Query(
        """
        UPDATE LedgerTransaction t SET t.categoryMajor = :toMajor, t.categoryMinor = :toMinor
         WHERE t.chatId = :chatId AND t.categoryMajor = :major AND (:minor IS NULL OR t.categoryMinor = :minor)
        """,
    )
    fun moveCategory(chatId: Long, major: String, minor: String?, toMajor: String, toMinor: String?): Int
}

interface LedgerQuestionRepository : JpaRepository<LedgerQuestion, Long> {
    fun findTop20ByStatusAndAskAtLessThanEqualOrderByAskAt(status: LedgerQuestionStatus, now: ZonedDateTime): List<LedgerQuestion>

    fun findByTransactionId(transactionId: Long): LedgerQuestion?

    fun findAllByTransactionIdIn(transactionIds: Collection<Long>): List<LedgerQuestion>

    fun findTop100ByChatIdOrderByIdDesc(chatId: Long): List<LedgerQuestion>

    fun findTop100ByChatIdAndStatusOrderByIdDesc(chatId: Long, status: LedgerQuestionStatus): List<LedgerQuestion>

    fun findByChatIdAndTelegramMessageId(chatId: Long, telegramMessageId: Int): LedgerQuestion?

    fun findFirstByChatIdAndStatusOrderByAskedAtDesc(chatId: Long, status: LedgerQuestionStatus): LedgerQuestion?

    fun findTop10ByStatusAndInterpretedAtIsNullAndInterpretAttemptsLessThanOrderByAnsweredAt(
        status: LedgerQuestionStatus,
        attempts: Int,
    ): List<LedgerQuestion>

    fun findTop20ByChatIdAndStatusInOrderByAskAtDesc(chatId: Long, statuses: Collection<LedgerQuestionStatus>): List<LedgerQuestion>

    @Query(
        """
        SELECT q.answerText FROM LedgerQuestion q, LedgerTransaction t
         WHERE t.id = q.transactionId AND t.merchantId = :merchantId
           AND q.status = com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus.ANSWERED
         ORDER BY q.answeredAt DESC
         LIMIT 20
        """,
    )
    fun findRecentAnswers(merchantId: Long): List<String>
}

interface LedgerFxRateRepository : JpaRepository<LedgerFxRate, Long> {
    fun findByCurrencyAndRateDate(currency: String, rateDate: LocalDate): LedgerFxRate?
}

interface LedgerCategoryRepository : JpaRepository<LedgerCategoryEntry, Long> {
    fun findAllByChatIdOrderBySortOrderAscIdAsc(chatId: Long): List<LedgerCategoryEntry>

    fun findByChatIdAndMajorAndMinor(chatId: Long, major: String, minor: String): LedgerCategoryEntry?

    fun findAllByChatIdAndMajor(chatId: Long, major: String): List<LedgerCategoryEntry>
}

interface LedgerItemRepository : JpaRepository<LedgerItem, Long> {
    @Modifying
    @Query(
        """
        UPDATE LedgerItem i SET i.categoryMajor = :toMajor, i.categoryMinor = :toMinor
         WHERE i.categoryMajor = :major AND (:minor IS NULL OR i.categoryMinor = :minor)
           AND i.transactionId IN (SELECT t.id FROM LedgerTransaction t WHERE t.chatId = :chatId)
        """,
    )
    fun moveCategory(chatId: Long, major: String, minor: String?, toMajor: String, toMinor: String?): Int

    fun findAllByTransactionIdInOrderById(transactionIds: Collection<Long>): List<LedgerItem>

    @Modifying
    @Query("DELETE FROM LedgerItem i WHERE i.transactionId = :transactionId")
    fun deleteAllByTransactionId(transactionId: Long): Int
}

interface LedgerTagRepository : JpaRepository<LedgerTag, Long> {
    fun findByChatIdAndName(chatId: Long, name: String): LedgerTag?

    fun findAllByChatIdOrderByIdDesc(chatId: Long): List<LedgerTag>

    fun findAllByChatIdAndStartsOnLessThanEqualAndEndsOnGreaterThanEqual(chatId: Long, startsOn: LocalDate, endsOn: LocalDate): List<LedgerTag>
}

interface LedgerTransactionTagRepository : JpaRepository<LedgerTransactionTag, Long> {
    fun findAllByTagId(tagId: Long): List<LedgerTransactionTag>

    fun findAllByTagIdIn(tagIds: Collection<Long>): List<LedgerTransactionTag>

    fun findAllByTransactionIdIn(transactionIds: Collection<Long>): List<LedgerTransactionTag>

    fun existsByTagIdAndTransactionId(tagId: Long, transactionId: Long): Boolean

    @Modifying
    @Query("DELETE FROM LedgerTransactionTag t WHERE t.tagId = :tagId AND t.transactionId = :transactionId")
    fun deleteLink(tagId: Long, transactionId: Long): Int

    @Modifying
    @Query("DELETE FROM LedgerTransactionTag t WHERE t.tagId = :tagId")
    fun deleteAllByTagId(tagId: Long): Int

    @Modifying
    @Query("DELETE FROM LedgerTransactionTag t WHERE t.transactionId = :transactionId")
    fun deleteAllByTransactionId(transactionId: Long): Int
}

interface LedgerOrderRepository : JpaRepository<LedgerOrder, Long> {
    @Query("SELECT o.externalId FROM LedgerOrder o WHERE o.chatId = :chatId AND o.source = :source AND o.externalId IN :externalIds")
    fun findUsedExternalIds(chatId: Long, source: LedgerOrderSource, externalIds: Collection<String>): List<String>

    fun findByTransactionId(transactionId: Long): LedgerOrder?
}

interface LedgerNotificationTemplateRepository : JpaRepository<LedgerNotificationTemplate, Long> {
    fun findAllByOrderById(): List<LedgerNotificationTemplate>

    fun findFirstByPattern(pattern: String): LedgerNotificationTemplate?
}

interface LedgerNotificationFilterRepository : JpaRepository<LedgerNotificationFilter, Long> {
    fun findAllByOrderById(): List<LedgerNotificationFilter>

    fun findFirstByType(type: LedgerNotificationFilterType): LedgerNotificationFilter?
}

interface LedgerTemplateProposalRepository : JpaRepository<LedgerTemplateProposal, Long> {
    fun findByRawMessageId(rawMessageId: Long): LedgerTemplateProposal?

    fun findAllByRawMessageIdIn(rawMessageIds: Collection<Long>): List<LedgerTemplateProposal>

    fun findTop10ByStatusOrderById(status: LedgerTemplateProposalStatus): List<LedgerTemplateProposal>

    fun findTop20ByChatIdAndStatusInOrderByIdDesc(chatId: Long, statuses: Collection<LedgerTemplateProposalStatus>): List<LedgerTemplateProposal>

    fun findAllByChatIdAndStatusIn(chatId: Long, statuses: Collection<LedgerTemplateProposalStatus>): List<LedgerTemplateProposal>
}
