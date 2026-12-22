package com.nokchax.toy.crawl.engine

import com.nokchax.toy.common.domain.crawl.*
import com.nokchax.toy.common.domain.notification.Notifier
import com.nokchax.toy.common.function.ellipsis
import com.nokchax.toy.common.function.now
import com.nokchax.toy.crawl.config.CrawlProperties
import com.nokchax.toy.crawl.extract.ExtractedItem
import com.nokchax.toy.crawl.extract.NumberParser
import com.nokchax.toy.crawl.extract.resultHash
import com.nokchax.toy.crawl.extract.snapshot
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.ZonedDateTime

@Component
class CrawlResultRecorder(
    private val crawlRepository: CrawlRepository,
    private val itemRepository: CrawlItemRepository,
    private val historyRepository: CrawlHistoryRepository,
    private val valueRepository: CrawlValueRepository,
    private val notifier: Notifier,
    private val properties: CrawlProperties,
    private val clock: Clock,
) {

    @Transactional
    fun recordSuccess(crawl: Crawl, items: List<ExtractedItem>, startedAt: ZonedDateTime): CrawlRunResult {
        val now = clock.now()
        val seen = itemRepository.saveUnseen(crawl.id, items)

        val passed = items.applyFilters(crawl.filters)
        val hash = passed.resultHash()

        val value = if (crawl.trackValue) passed.firstOrNull()?.let { valueRepository.save(it.toValue(crawl.id, now)) } else null

        val toNotify = itemsToNotify(crawl, passed, seen, hash)
        if (toNotify != null) notifier.send(crawl.chatId, message(crawl, toNotify), crawl.id)

        crawlRepository.markSuccess(crawl.id, now, hash, passed.snapshot())
        val notified = toNotify?.size ?: 0
        historyRepository.save(history(crawl, startedAt, now, CrawlStatus.SUCCESS, itemCount = items.size, newCount = notified))

        return CrawlRunResult(CrawlStatus.SUCCESS, items.size, passed.size, notified, value = value?.numValue)
    }

    @Transactional
    fun recordFailure(crawl: Crawl, startedAt: ZonedDateTime, error: String): CrawlRunResult {
        val now = clock.now()
        val message = error.ellipsis(MAX_ERROR_LENGTH)

        historyRepository.save(history(crawl, startedAt, now, CrawlStatus.FAILURE, error = message))
        crawlRepository.increaseFailCount(crawl.id, now)

        val failures = crawlRepository.findFailCount(crawl.id) ?: 0
        val disabled = failures >= properties.maxFailures
        if (disabled && crawlRepository.deactivate(crawl.id, now) > 0) {
            notifier.send(crawl.chatId, MessageRenderer.disabled(crawl.name, crawl.id, failures, message), crawl.id)
        }

        return CrawlRunResult(CrawlStatus.FAILURE, error = message, disabled = disabled)
    }

    /** 알릴 것이 없으면 null. 등록하고 처음 도는 것은 알리지 않는다 */
    private fun itemsToNotify(crawl: Crawl, passed: List<ExtractedItem>, seen: Set<String>, hash: String): List<ExtractedItem>? {
        if (crawl.lastRunAt == null) return null
        return when (crawl.notifyMode) {
            NotifyMode.NEW_ITEMS -> passed.filter { it.identityHash !in seen }.ifEmpty { null }
            NotifyMode.CHANGED -> passed.takeIf { hash != crawl.lastHash }
            NotifyMode.ALWAYS -> passed
        }
    }

    private fun message(crawl: Crawl, items: List<ExtractedItem>): String {
        if (crawl.notifyMode == NotifyMode.CHANGED) return MessageRenderer.changed(crawl.name, crawl.lastSnapshot?.lines(), items, properties.maxItemsPerMessage)
        return MessageRenderer.items(crawl.name, crawl.notifyMode, items, properties.maxItemsPerMessage)
    }

    private fun history(crawl: Crawl, startedAt: ZonedDateTime, now: ZonedDateTime, status: CrawlStatus, itemCount: Int = 0, newCount: Int = 0, error: String? = null) = CrawlHistory(crawl.id, startedAt, Duration.between(startedAt, now).toMillis(), status, itemCount, newCount, error)

    companion object {
        private const val MAX_ERROR_LENGTH = 1000
    }
}

data class CrawlRunResult(
    val status: CrawlStatus,
    val itemCount: Int = 0,
    val passedCount: Int = 0,
    val notifiedCount: Int = 0,
    val error: String? = null,
    val disabled: Boolean = false,
    val value: BigDecimal? = null,
)

fun ExtractedItem.toValue(crawlId: Long, observedAt: ZonedDateTime) = CrawlValue(crawlId, observedAt, NumberParser.parseFirstNumber(text), text)

fun CrawlItemRepository.saveUnseen(crawlId: Long, items: List<ExtractedItem>): Set<String> {
    val seen = if (items.isEmpty()) emptySet() else findSeenHashes(crawlId, items.map { it.identityHash })
    saveAll(items.filter { it.identityHash !in seen }.map { CrawlItem(crawlId, it.identityHash, it.text, it.url) })
    return seen
}
