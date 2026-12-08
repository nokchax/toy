package com.nokchax.toy.crawl.service

import com.nokchax.toy.common.domain.crawl.*
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.crawl.config.CrawlProperties
import com.nokchax.toy.crawl.engine.CrawlRunResult
import com.nokchax.toy.crawl.engine.CrawlRunner
import com.nokchax.toy.crawl.engine.applyFilters
import com.nokchax.toy.crawl.engine.saveUnseen
import com.nokchax.toy.crawl.engine.toValue
import com.nokchax.toy.crawl.extract.ExtractedItem
import com.nokchax.toy.crawl.extract.resultHash
import com.nokchax.toy.crawl.extract.snapshot
import com.nokchax.toy.crawl.fetch.FetchException
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.net.URI
import java.time.Clock
import java.time.ZoneOffset
import java.time.ZonedDateTime

@Service
class CrawlService(
    private val pageRepository: PageRepository,
    private val crawlRepository: CrawlRepository,
    private val itemRepository: CrawlItemRepository,
    private val historyRepository: CrawlHistoryRepository,
    private val valueRepository: CrawlValueRepository,
    private val runner: CrawlRunner,
    private val transaction: TransactionTemplate,
    private val properties: CrawlProperties,
    private val clock: Clock,
) {

    fun preview(url: String, selector: String, selectorType: SelectorType = SelectorType.CSS, fetchMethod: FetchMethod = FetchMethod.HTTP): Preview {
        val items = fetchItems(validateUrl(url), selector, selectorType, fetchMethod)
        return preview(url, items)
    }

    fun register(command: RegisterCrawl): Pair<CrawlView, Preview> {
        val name = command.name.trim().ifBlank { botError("이름이 비어있다옹") }
        if (name.length > 64) botError("이름은 64자까지다옹")
        if (command.selector.length > 512) botError("selector 는 512자까지다옹")
        val url = validateUrl(command.url)
        val cron = CronSchedule.normalize(command.cron)
        if (crawlRepository.countByChatId(command.chatId) >= properties.maxCrawlsPerChat) {
            botError("크롤은 ${properties.maxCrawlsPerChat}개까지 등록할 수 있다옹")
        }

        val items = fetchItems(url, command.selector, command.selectorType, command.fetchMethod)

        val view = transaction.execute {
            val page = pageRepository.findFirstByUrl(url) ?: pageRepository.save(Page(url))
            val crawl = crawlRepository.save(
                Crawl(
                    page = page,
                    chatId = command.chatId,
                    name = name,
                    selector = command.selector,
                    selectorType = command.selectorType,
                    cron = cron,
                    notifyMode = command.notifyMode,
                    fetchMethod = command.fetchMethod,
                ),
            )
            baseline(crawl, items)
            CrawlView.of(crawl)
        }

        return view to preview(url, items)
    }

    fun list(chatId: Long): List<CrawlView> = crawlRepository.findAllByChatIdOrderById(chatId).map { CrawlView.of(it) }

    fun get(chatId: Long, id: Long): CrawlView = CrawlView.of(load(chatId, id))

    fun addFilter(chatId: Long, id: Long, op: FilterOp, pattern: String, field: FilterField = FilterField.TEXT): CrawlView = modify(chatId, id) { it.addFilter(op, pattern, field) }

    fun removeFilter(chatId: Long, id: Long, seq: Int): CrawlView = modify(chatId, id) { it.removeFilter(seq) }

    fun setActive(chatId: Long, id: Long, active: Boolean): CrawlView = modify(chatId, id) {
        if (active) it.activate(now()) else it.deactivate()
    }

    fun changeCron(chatId: Long, id: Long, cron: String): CrawlView = modify(chatId, id) {
        it.changeCron(cron, now())
    }

    fun changeMode(chatId: Long, id: Long, mode: NotifyMode): CrawlView = modify(chatId, id) { it.changeMode(mode) }

    fun changeFetchMethod(chatId: Long, id: Long, fetchMethod: FetchMethod): CrawlView {
        val crawl = load(chatId, id)
        if (crawl.fetchMethod == fetchMethod) return CrawlView.of(crawl)

        val items = fetchItems(crawl.page.url, crawl.selector, crawl.selectorType, fetchMethod)

        return modify(chatId, id) {
            it.changeFetchMethod(fetchMethod)
            baseline(it, items)
        }
    }

    private fun baseline(crawl: Crawl, items: List<ExtractedItem>) {
        itemRepository.saveUnseen(crawl.id, items)
        val passed = items.applyFilters(crawl.filters)
        crawl.markBaseline(now(), passed.resultHash(), passed.snapshot())
    }

    fun delete(chatId: Long, id: Long): String = transaction.execute {
        val crawl = load(chatId, id)
        itemRepository.deleteAllByCrawlId(crawl.id)
        historyRepository.deleteAllByCrawlId(crawl.id)
        valueRepository.deleteAllByCrawlId(crawl.id)
        crawlRepository.delete(crawl)
        crawl.name
    }

    fun history(chatId: Long, id: Long): List<HistoryView> {
        load(chatId, id)
        return historyRepository.findTop10ByCrawlIdOrderByIdDesc(id).map {
            HistoryView(it.startedAt, it.status, it.durationMs, it.itemCount, it.newCount, it.error)
        }
    }

    fun changeTrackValue(chatId: Long, id: Long, track: Boolean): TrackResult {
        if (!track) return TrackResult(modify(chatId, id) { it.changeTrackValue(false) }, null)

        val crawl = load(chatId, id)
        val items = fetchItems(crawl.page.url, crawl.selector, crawl.selectorType, crawl.fetchMethod)
        val first = items.applyFilters(crawl.filters).firstOrNull() ?: botError("필터를 통과한 항목이 없어서 읽을 값이 없다옹")

        return transaction.execute {
            val target = load(chatId, id)
            target.changeTrackValue(true)
            val value = valueRepository.save(first.toValue(target.id, now()))
            crawlRepository.flush()
            TrackResult(CrawlView.of(target), ValueView.of(value))
        }
    }

    fun values(chatId: Long, id: Long, since: ZonedDateTime? = null): List<ValueView> {
        load(chatId, id)
        return valueRepository.findTop5000ByCrawlIdAndObservedAtGreaterThanEqualOrderByObservedAtDesc(id, since ?: ALL)
            .asReversed()
            .map { ValueView.of(it) }
    }

    fun runNow(chatId: Long, id: Long): CrawlRunResult {
        load(chatId, id)
        return runner.run(id)
    }

    private fun load(chatId: Long, id: Long): Crawl = crawlRepository.findWithPageById(id)?.takeIf { it.chatId == chatId } ?: botError("${id}번 크롤이 없다옹")

    private fun modify(chatId: Long, id: Long, block: (Crawl) -> Unit): CrawlView = transaction.execute {
        val crawl = load(chatId, id)
        block(crawl)
        crawlRepository.flush()
        CrawlView.of(crawl)
    }

    private fun fetchItems(url: String, selector: String, selectorType: SelectorType, fetchMethod: FetchMethod): List<ExtractedItem> {
        if (selector.isBlank()) botError("selector 가 비어있다옹")
        val items = try {
            runner.items(url, selector, selectorType, fetchMethod)
        } catch (e: FetchException) {
            botError("페이지를 가져오지 못했다옹: ${e.message}")
        }
        if (items.isEmpty()) botError("selector 에 걸리는 항목이 없다옹: $selector")
        return items
    }

    private fun preview(url: String, items: List<ExtractedItem>) = Preview(url, items.size, items.take(properties.previewSize))

    private fun now() = ZonedDateTime.now(clock)

    private fun validateUrl(url: String): String {
        val uri = runCatching { URI(url.trim()) }.getOrNull()
        if (uri == null || uri.scheme !in setOf("http", "https") || uri.host.isNullOrBlank()) {
            botError("http(s) 주소만 된다옹: $url")
        }
        if (url.length > 2048) botError("url 이 너무 길다옹")
        return url.trim()
    }

    companion object {
        private val ALL = ZonedDateTime.of(2000, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC)
    }
}
