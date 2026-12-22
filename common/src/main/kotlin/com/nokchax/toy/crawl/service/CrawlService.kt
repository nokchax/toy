package com.nokchax.toy.crawl.service

import com.nokchax.toy.common.domain.crawl.*
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.now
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

    fun register(command: RegisterCrawl): RegisteredCrawl {
        val name = validateName(command.name)
        if (command.selector.length > MAX_SELECTOR_LENGTH) botError("selector 는 ${MAX_SELECTOR_LENGTH}자까지다옹")
        val url = validateUrl(command.url)
        val cron = CronSchedule.normalize(command.cron)
        checkLimit(command.chatId)

        val items = fetchItems(url, command.selector, command.selectorType, command.fetchMethod)
        val crawl = save(command.copy(name = name, url = url, cron = cron), items)
        return RegisteredCrawl(crawl, preview(url, items))
    }

    fun list(chatId: Long): List<CrawlView> = crawlRepository.findAllByChatIdOrderById(chatId).map { CrawlView.of(it) }

    fun get(chatId: Long, id: Long): CrawlView = CrawlView.of(load(chatId, id))

    fun addFilter(chatId: Long, id: Long, op: FilterOp, pattern: String, field: FilterField = FilterField.TEXT): CrawlView = modify(chatId, id) { it.addFilter(op, pattern, field) }

    fun removeFilter(chatId: Long, id: Long, seq: Int): CrawlView = modify(chatId, id) { it.removeFilter(seq) }

    fun setActive(chatId: Long, id: Long, active: Boolean): CrawlView = modify(chatId, id) {
        if (active) it.activate(clock.now()) else it.deactivate()
    }

    fun changeCron(chatId: Long, id: Long, cron: String): CrawlView = modify(chatId, id) {
        it.changeCron(cron, clock.now())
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
        return historyRepository.findTop10ByCrawlIdOrderByIdDesc(id).map { HistoryView.of(it) }
    }

    fun changeTrackValue(chatId: Long, id: Long, track: Boolean): TrackResult {
        if (track) return startTracking(chatId, id)
        return TrackResult(modify(chatId, id) { it.changeTrackValue(false) }, null)
    }

    fun values(chatId: Long, id: Long, since: ZonedDateTime? = null): List<ValueView> {
        load(chatId, id)
        return valueRepository.findTop5000ByCrawlIdAndObservedAtGreaterThanEqualOrderByObservedAtDesc(id, since ?: LONG_AGO)
            .asReversed()
            .map { ValueView.of(it) }
    }

    fun runNow(chatId: Long, id: Long): CrawlRunResult {
        load(chatId, id)
        return runner.run(id)
    }

    private fun save(command: RegisterCrawl, items: List<ExtractedItem>): CrawlView = transaction.execute {
        val page = pageRepository.findFirstByUrl(command.url) ?: pageRepository.save(Page(command.url))
        val crawl = crawlRepository.save(
            Crawl(
                page = page,
                chatId = command.chatId,
                name = command.name,
                selector = command.selector,
                selectorType = command.selectorType,
                cron = command.cron,
                notifyMode = command.notifyMode,
                fetchMethod = command.fetchMethod,
            ),
        )
        baseline(crawl, items)
        CrawlView.of(crawl)
    }

    /** 지금 보이는 항목은 이미 본 것으로 친다 */
    private fun baseline(crawl: Crawl, items: List<ExtractedItem>) {
        itemRepository.saveUnseen(crawl.id, items)
        val passed = items.applyFilters(crawl.filters)
        crawl.markBaseline(clock.now(), passed.resultHash(), passed.snapshot())
    }

    /** 켜는 자리에서 한 번 읽어 첫 값을 남긴다 */
    private fun startTracking(chatId: Long, id: Long): TrackResult {
        val crawl = load(chatId, id)
        val items = fetchItems(crawl.page.url, crawl.selector, crawl.selectorType, crawl.fetchMethod)
        val first = items.applyFilters(crawl.filters).firstOrNull() ?: botError("필터를 통과한 항목이 없어서 읽을 값이 없다옹")

        return transaction.execute {
            val target = load(chatId, id)
            target.changeTrackValue(true)
            val value = valueRepository.save(first.toValue(target.id, clock.now()))
            crawlRepository.flush()
            TrackResult(CrawlView.of(target), ValueView.of(value))
        }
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

    private fun checkLimit(chatId: Long) {
        if (crawlRepository.countByChatId(chatId) >= properties.maxCrawlsPerChat) botError("크롤은 ${properties.maxCrawlsPerChat}개까지 등록할 수 있다옹")
    }

    private fun validateName(text: String): String {
        val name = text.trim().ifBlank { botError("이름이 비어있다옹") }
        if (name.length > MAX_NAME_LENGTH) botError("이름은 ${MAX_NAME_LENGTH}자까지다옹")
        return name
    }

    private fun validateUrl(url: String): String {
        val uri = runCatching { URI(url.trim()) }.getOrNull()
        if (uri == null || uri.scheme !in SCHEMES || uri.host.isNullOrBlank()) {
            botError("http(s) 주소만 된다옹: $url")
        }
        if (url.length > MAX_URL_LENGTH) botError("url 이 너무 길다옹")
        return url.trim()
    }

    companion object {
        private const val MAX_NAME_LENGTH = 64
        private const val MAX_SELECTOR_LENGTH = 512
        private const val MAX_URL_LENGTH = 2048
        private val SCHEMES = setOf("http", "https")
        private val LONG_AGO = ZonedDateTime.of(2000, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC)
    }
}
