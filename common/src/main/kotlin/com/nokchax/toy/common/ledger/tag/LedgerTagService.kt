package com.nokchax.toy.common.ledger.tag

import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerTag
import com.nokchax.toy.common.domain.ledger.LedgerTagRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionTag
import com.nokchax.toy.common.domain.ledger.LedgerTransactionTagRepository
import com.nokchax.toy.common.domain.ledger.displayNamesOf
import com.nokchax.toy.common.domain.ledger.getInChat
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.ledger.summary.CategoryShare
import com.nokchax.toy.common.ledger.summary.Total
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.ZonedDateTime

@Service
class LedgerTagService(
    private val tagRepository: LedgerTagRepository,
    private val linkRepository: LedgerTransactionTagRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}

    @Transactional
    fun create(chatId: Long, name: String, startsOn: LocalDate?, endsOn: LocalDate?): TagView {
        val tag = tagOrCreate(chatId, normalize(name))
        if (startsOn == null) return view(tag, added = 0)

        tag.changePeriod(startsOn, endsOn ?: startsOn)
        val added = paidWithin(chatId, startsOn, endsOn ?: startsOn).count { link(tag, it.id) }
        log.info { "태그 ${tag.name} 기간 ${tag.startsOn} ~ ${tag.endsOn}, 결제 ${added}건 붙임" }
        return view(tag, added)
    }

    @Transactional
    fun attach(chatId: Long, transactionId: Long, name: String): TagView {
        val transaction = transactionRepository.getInChat(chatId, transactionId)
        val tag = tagOrCreate(chatId, normalize(name))
        return view(tag, added = if (link(tag, transaction.id)) 1 else 0)
    }

    @Transactional
    fun detach(chatId: Long, transactionId: Long, name: String): TagView {
        val transaction = transactionRepository.getInChat(chatId, transactionId)
        val tag = tag(chatId, name)
        if (linkRepository.deleteLink(tag.id, transaction.id) == 0) botError("#$transactionId 에는 ${tag.name} 태그가 없다옹")
        return view(tag, added = 0)
    }

    @Transactional
    fun delete(chatId: Long, name: String): Int {
        val tag = tag(chatId, name)
        val detached = linkRepository.deleteAllByTagId(tag.id)
        tagRepository.delete(tag)
        log.info { "태그 ${tag.name} 지움 (결제 ${detached}건에서 뗌)" }
        return detached
    }

    @Transactional(readOnly = true)
    fun list(chatId: Long): List<TagSummary> {
        val tags = tagRepository.findAllByChatIdOrderByIdDesc(chatId)
        val links = linkRepository.findAllByTagIdIn(tags.map { it.id }).groupBy({ it.tagId }, { it.transactionId })
        val transactions = transactionRepository.findAllById(links.values.flatten().toSet()).associateBy { it.id }
        return tags.map { tag -> TagSummary.of(tag, links[tag.id].orEmpty().mapNotNull { transactions[it] }) }
    }

    @Transactional(readOnly = true)
    fun report(chatId: Long, name: String): TagReport {
        val tag = tag(chatId, name)
        val tagged = transactionRepository.findAllById(linkRepository.findAllByTagId(tag.id).map { it.transactionId }).sortedBy { it.paidAt }
        val live = tagged.filter { !it.canceled }
        val merchants = merchantRepository.displayNamesOf(tagged)
        return TagReport(
            name = tag.name,
            startsOn = tag.startsOn,
            endsOn = tag.endsOn,
            total = Total.of(live),
            categories = CategoryShare.listOf(live),
            days = dayTotals(live),
            payments = tagged.map { TaggedPayment.of(it, it.merchantId?.let { id -> merchants[id] }) },
        )
    }

    @Transactional
    fun autoTag(transaction: LedgerTransaction): List<String> {
        val date = localDate(transaction.paidAt)
        return tagRepository.findAllByChatIdAndStartsOnLessThanEqualAndEndsOnGreaterThanEqual(transaction.chatId, date, date)
            .filter { link(it, transaction.id) }
            .onEach { log.info { "결제 #${transaction.id} 에 태그 ${it.name} 붙임 (기간 ${it.startsOn} ~ ${it.endsOn})" } }
            .map { it.name }
    }

    @Transactional(readOnly = true)
    fun namesOf(transactionIds: Collection<Long>): Map<Long, List<String>> {
        if (transactionIds.isEmpty()) return emptyMap()
        val links = linkRepository.findAllByTransactionIdIn(transactionIds)
        val names = tagRepository.findAllById(links.map { it.tagId }.toSet()).associate { it.id to it.name }
        return links.groupBy({ it.transactionId }, { names[it.tagId] }).mapValues { (_, list) -> list.filterNotNull().sorted() }
    }

    @Transactional
    fun detachAll(transactionId: Long): Int = linkRepository.deleteAllByTransactionId(transactionId)

    private fun paidWithin(chatId: Long, first: LocalDate, last: LocalDate): List<LedgerTransaction> = transactionRepository.findAllByChatIdAndPaidAtGreaterThanEqualAndPaidAtLessThan(
        chatId,
        first.atStartOfDay(clock.zone),
        last.plusDays(1).atStartOfDay(clock.zone),
    )

    private fun dayTotals(transactions: List<LedgerTransaction>): List<DayTotal> = transactions
        .groupBy { localDate(it.paidAt) }
        .map { (date, rows) -> DayTotal(date, Total.of(rows)) }
        .sortedBy { it.date }

    private fun link(tag: LedgerTag, transactionId: Long): Boolean {
        if (linkRepository.existsByTagIdAndTransactionId(tag.id, transactionId)) return false
        linkRepository.save(LedgerTransactionTag(transactionId, tag.id))
        return true
    }

    private fun localDate(time: ZonedDateTime): LocalDate = time.withZoneSameInstant(clock.zone).toLocalDate()

    private fun tagOrCreate(chatId: Long, name: String): LedgerTag = tagRepository.findByChatIdAndName(chatId, name)
        ?: tagRepository.save(LedgerTag(chatId, name)).also { log.info { "태그 ${it.name} 만듦" } }

    private fun tag(chatId: Long, name: String): LedgerTag = tagRepository.findByChatIdAndName(chatId, normalize(name)) ?: botError("없는 태그다옹: $name")

    private fun view(tag: LedgerTag, added: Int) = TagView(tag.name, tag.startsOn, tag.endsOn, linkRepository.findAllByTagId(tag.id).size, added)

    companion object {
        fun normalize(name: String): String {
            val trimmed = name.trim().removePrefix("#").trim()
            if (trimmed.isEmpty()) botError("태그 이름이 비었다옹")
            if (trimmed.any { it.isWhitespace() }) botError("태그 이름에는 띄어쓰기를 못 쓴다옹 (예: 공주여행): $trimmed")
            if (trimmed.length > LedgerTag.NAME_LENGTH) botError("태그 이름은 ${LedgerTag.NAME_LENGTH}자까지다옹")
            return trimmed
        }
    }
}
