package com.nokchax.toy.crawl.service

import com.nokchax.toy.common.domain.crawl.*
import com.nokchax.toy.common.function.now
import com.nokchax.toy.crawl.engine.CrawlRunResult
import com.nokchax.toy.crawl.engine.CrawlRunner
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/** 등록한 크롤을 보고, 설정을 바꾸고, 지우고, 지금 실행한다 */
@Service
class CrawlService(
    private val crawlRepository: CrawlRepository,
    private val itemRepository: CrawlItemRepository,
    private val historyRepository: CrawlHistoryRepository,
    private val valueRepository: CrawlValueRepository,
    private val pageReader: CrawlPageReader,
    private val runner: CrawlRunner,
    private val transaction: TransactionTemplate,
    private val clock: Clock,
) {
    fun list(chatId: Long): List<CrawlView> = crawlRepository.findAllByChatIdOrderById(chatId).map { CrawlView.of(it) }

    fun get(chatId: Long, id: Long): CrawlView = CrawlView.of(crawlRepository.load(chatId, id))

    fun history(chatId: Long, id: Long): List<HistoryView> {
        crawlRepository.load(chatId, id)
        return historyRepository.findTop10ByCrawlIdOrderByIdDesc(id).map { HistoryView.of(it) }
    }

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
        val crawl = crawlRepository.load(chatId, id)
        if (crawl.fetchMethod == fetchMethod) return CrawlView.of(crawl)

        val items = pageReader.read(crawl, fetchMethod)
        return modify(chatId, id) {
            it.changeFetchMethod(fetchMethod)
            itemRepository.saveBaseline(it, items, clock.now())
        }
    }

    fun delete(chatId: Long, id: Long): String = transaction.execute {
        val crawl = crawlRepository.load(chatId, id)
        itemRepository.deleteAllByCrawlId(crawl.id)
        historyRepository.deleteAllByCrawlId(crawl.id)
        valueRepository.deleteAllByCrawlId(crawl.id)
        crawlRepository.delete(crawl)
        crawl.name
    }

    fun runNow(chatId: Long, id: Long): CrawlRunResult {
        crawlRepository.load(chatId, id)
        return runner.run(id)
    }

    private fun modify(chatId: Long, id: Long, block: (Crawl) -> Unit): CrawlView = transaction.execute {
        val crawl = crawlRepository.load(chatId, id)
        block(crawl)
        crawlRepository.flush()
        CrawlView.of(crawl)
    }
}
