package com.nokchax.toy.common.ledger.tag

import com.nokchax.toy.common.domain.ledger.Category
import com.nokchax.toy.common.domain.ledger.LedgerMerchantRepository
import com.nokchax.toy.common.domain.ledger.LedgerTag
import com.nokchax.toy.common.domain.ledger.LedgerTagRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransaction
import com.nokchax.toy.common.domain.ledger.LedgerTransactionRepository
import com.nokchax.toy.common.domain.ledger.LedgerTransactionTag
import com.nokchax.toy.common.domain.ledger.LedgerTransactionTagRepository
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.ledger.summary.CategoryShare
import com.nokchax.toy.common.ledger.summary.LedgerSummaryService
import com.nokchax.toy.common.ledger.summary.Total
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * 가계부 태그: 여행처럼 분류와 상관없이 결제를 묶는다.
 * 기간을 주면 그 기간 결제에 붙이고, 나중에 들어오는 결제(알림 · 직접 기록)에도 autoTag 로 붙인다.
 * 기간 안이어도 상관없는 결제는 detach 로 뗀다. 합계는 요약과 같이 원화 · 취소 제외다.
 */
@Service
class LedgerTagService(
    private val tagRepository: LedgerTagRepository,
    private val linkRepository: LedgerTransactionTagRepository,
    private val transactionRepository: LedgerTransactionRepository,
    private val merchantRepository: LedgerMerchantRepository,
    private val summaryService: LedgerSummaryService,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}

    /** 태그를 만든다 (있으면 그대로). 기간을 주면 기간을 바꾸고 그 기간 결제에 붙인다 */
    @Transactional
    fun create(chatId: Long, name: String, startsOn: LocalDate?, endsOn: LocalDate?): TagView {
        val tag = tagOrCreate(chatId, normalize(name))
        if (startsOn == null) return view(tag, added = 0)

        tag.changePeriod(startsOn, endsOn ?: startsOn)
        val from = startsOn.atStartOfDay(clock.zone)
        val to = (endsOn ?: startsOn).plusDays(1).atStartOfDay(clock.zone)
        val added = transactionRepository.findAllByChatIdAndPaidAtGreaterThanEqualAndPaidAtLessThan(chatId, from, to).count { link(tag, it.id) }
        log.info { "태그 ${tag.name} 기간 ${tag.startsOn} ~ ${tag.endsOn}, 결제 ${added}건 붙임" }
        return view(tag, added)
    }

    /** 결제 하나에 태그를 붙인다. 없는 태그면 기간 없이 만든다 */
    @Transactional
    fun attach(chatId: Long, transactionId: Long, name: String): TagView {
        val transaction = transaction(chatId, transactionId)
        val tag = tagOrCreate(chatId, normalize(name))
        return view(tag, added = if (link(tag, transaction.id)) 1 else 0)
    }

    /** 결제 하나에서 태그를 뗀다 (기간 안이어도 다시 붙지 않는다) */
    @Transactional
    fun detach(chatId: Long, transactionId: Long, name: String): TagView {
        val transaction = transaction(chatId, transactionId)
        val tag = tag(chatId, name)
        if (linkRepository.deleteLink(tag.id, transaction.id) == 0) botError("#$transactionId 에는 ${tag.name} 태그가 없다옹")
        return view(tag, added = 0)
    }

    /** 태그를 지운다. 결제는 그대로 두고 태그만 떨어진다. 떨어진 결제 수 */
    @Transactional
    fun delete(chatId: Long, name: String): Int {
        val tag = tag(chatId, name)
        val detached = linkRepository.deleteAllByTagId(tag.id)
        tagRepository.delete(tag)
        log.info { "태그 ${tag.name} 지움 (결제 ${detached}건에서 뗌)" }
        return detached
    }

    /** 태그 목록 (최근에 만든 것부터) */
    @Transactional(readOnly = true)
    fun list(chatId: Long): List<TagSummary> {
        val tags = tagRepository.findAllByChatIdOrderByIdDesc(chatId)
        val links = linkRepository.findAllByTagIdIn(tags.map { it.id }).groupBy({ it.tagId }, { it.transactionId })
        val transactions = transactionRepository.findAllById(links.values.flatten().toSet()).associateBy { it.id }
        return tags.map { tag ->
            val tagged = links[tag.id].orEmpty().mapNotNull { transactions[it] }
            TagSummary(tag.name, tag.startsOn, tag.endsOn, Total.of(tagged.filter { it.canceledAt == null }))
        }
    }

    /** 태그 하나: 합계 · 분류별 · 날짜별 · 결제 목록 (결제는 시간순, 취소도 표시해서 보여 준다) */
    @Transactional(readOnly = true)
    fun report(chatId: Long, name: String): TagReport {
        val tag = tag(chatId, name)
        val tagged = transactionRepository.findAllById(linkRepository.findAllByTagId(tag.id).map { it.transactionId }).sortedBy { it.paidAt }
        val live = tagged.filter { it.canceledAt == null }
        val merchants = merchantRepository.findAllById(tagged.mapNotNull { it.merchantId }.toSet()).associate { it.id to it.displayName }
        return TagReport(
            name = tag.name,
            startsOn = tag.startsOn,
            endsOn = tag.endsOn,
            total = Total.of(live),
            categories = summaryService.shares(live),
            days = live.groupBy { localDate(it.paidAt) }.map { (date, rows) -> DayTotal(date, Total.of(rows)) }.sortedBy { it.date },
            payments = tagged.map {
                TaggedPayment(
                    transactionId = it.id,
                    paidAt = it.paidAt,
                    merchant = it.merchantId?.let { id -> merchants[id] },
                    amount = it.amount,
                    currency = it.currency,
                    amountKrw = it.amountKrw,
                    category = it.category,
                    canceled = it.canceledAt != null,
                )
            },
        )
    }

    /** 새로 만든 결제에 기간이 맞는 태그를 붙인다 (알림 · 직접 기록에서 부른다). 붙인 태그 이름 */
    @Transactional
    fun autoTag(transaction: LedgerTransaction): List<String> {
        val date = localDate(transaction.paidAt)
        return tagRepository.findAllByChatIdAndStartsOnLessThanEqualAndEndsOnGreaterThanEqual(transaction.chatId, date, date)
            .filter { link(it, transaction.id) }
            .onEach { log.info { "결제 #${transaction.id} 에 태그 ${it.name} 붙임 (기간 ${it.startsOn} ~ ${it.endsOn})" } }
            .map { it.name }
    }

    /** 결제마다 붙은 태그 이름 (목록에 #태그 로 보여 준다) */
    @Transactional(readOnly = true)
    fun namesOf(transactionIds: Collection<Long>): Map<Long, List<String>> {
        if (transactionIds.isEmpty()) return emptyMap()
        val links = linkRepository.findAllByTransactionIdIn(transactionIds)
        val names = tagRepository.findAllById(links.map { it.tagId }.toSet()).associate { it.id to it.name }
        return links.groupBy({ it.transactionId }, { names[it.tagId] }).mapValues { (_, list) -> list.filterNotNull().sorted() }
    }

    /** 결제를 지우기 전에 붙은 태그를 뗀다 */
    @Transactional
    fun detachAll(transactionId: Long): Int = linkRepository.deleteAllByTransactionId(transactionId)

    /** 새로 붙였으면 true (이미 붙어 있으면 false) */
    private fun link(tag: LedgerTag, transactionId: Long): Boolean {
        if (linkRepository.existsByTagIdAndTransactionId(tag.id, transactionId)) return false
        linkRepository.save(LedgerTransactionTag(transactionId, tag.id))
        return true
    }

    private fun localDate(time: ZonedDateTime): LocalDate = time.withZoneSameInstant(clock.zone).toLocalDate()

    private fun tagOrCreate(chatId: Long, name: String): LedgerTag = tagRepository.findByChatIdAndName(chatId, name)
        ?: tagRepository.save(LedgerTag(chatId, name)).also { log.info { "태그 ${it.name} 만듦" } }

    private fun tag(chatId: Long, name: String): LedgerTag = tagRepository.findByChatIdAndName(chatId, normalize(name)) ?: botError("없는 태그다옹: $name")

    private fun transaction(chatId: Long, transactionId: Long): LedgerTransaction = transactionRepository.findById(transactionId)
        .filter { it.chatId == chatId }
        .orElse(null) ?: botError("없는 결제다옹: #$transactionId")

    private fun view(tag: LedgerTag, added: Int) = TagView(tag.name, tag.startsOn, tag.endsOn, linkRepository.findAllByTagId(tag.id).size, added)

    companion object {
        /** "#공주여행" → "공주여행". 띄어쓰기는 명령어 인자를 나누므로 쓰지 못한다 */
        fun normalize(name: String): String {
            val trimmed = name.trim().removePrefix("#").trim()
            if (trimmed.isEmpty()) botError("태그 이름이 비었다옹")
            if (trimmed.any { it.isWhitespace() }) botError("태그 이름에는 띄어쓰기를 못 쓴다옹 (예: 공주여행): $trimmed")
            if (trimmed.length > LedgerTag.NAME_LENGTH) botError("태그 이름은 ${LedgerTag.NAME_LENGTH}자까지다옹")
            return trimmed
        }
    }
}

data class TagView(
    val name: String,
    /** 자동으로 붙일 기간. 없으면 직접 붙인 결제만 */
    val startsOn: LocalDate?,
    val endsOn: LocalDate?,
    /** 붙은 결제 수 (취소 포함) */
    val payments: Int,
    /** 이번에 새로 붙인 결제 수 */
    val added: Int,
)

data class TagSummary(
    val name: String,
    val startsOn: LocalDate?,
    val endsOn: LocalDate?,
    /** 취소 뺀 원화 합계 */
    val total: Total,
)

data class TagReport(
    val name: String,
    val startsOn: LocalDate?,
    val endsOn: LocalDate?,
    /** 취소 뺀 원화 합계 */
    val total: Total,
    /** 결제의 대표 분류 기준 */
    val categories: List<CategoryShare>,
    val days: List<DayTotal>,
    /** 붙은 결제 전부 (취소 포함, 시간순) */
    val payments: List<TaggedPayment>,
)

data class DayTotal(
    val date: LocalDate,
    val total: Total,
)

data class TaggedPayment(
    val transactionId: Long,
    val paidAt: ZonedDateTime,
    val merchant: String?,
    val amount: BigDecimal,
    val currency: String,
    /** 원화 금액 (외화 환산 전이면 null) */
    val amountKrw: BigDecimal?,
    val category: Category?,
    val canceled: Boolean,
)
