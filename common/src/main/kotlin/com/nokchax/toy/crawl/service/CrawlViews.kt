package com.nokchax.toy.crawl.service

import com.nokchax.toy.common.domain.crawl.*
import com.nokchax.toy.crawl.extract.ExtractedItem
import java.math.BigDecimal
import java.time.ZonedDateTime

data class CrawlView(
    val id: Long,
    val name: String,
    val url: String,
    val selector: String,
    val selectorType: SelectorType,
    val cron: String,
    val notifyMode: NotifyMode,
    val fetchMethod: FetchMethod,
    val active: Boolean,
    val trackValue: Boolean,
    val nextRunAt: ZonedDateTime?,
    val lastRunAt: ZonedDateTime?,
    val failCount: Int,
    val filters: List<FilterView>,
) {
    companion object {
        fun of(crawl: Crawl) = CrawlView(
            id = crawl.id,
            name = crawl.name,
            url = crawl.page.url,
            selector = crawl.selector,
            selectorType = crawl.selectorType,
            cron = crawl.cron,
            notifyMode = crawl.notifyMode,
            fetchMethod = crawl.fetchMethod,
            active = crawl.active,
            trackValue = crawl.trackValue,
            nextRunAt = crawl.nextRunAt,
            lastRunAt = crawl.lastRunAt,
            failCount = crawl.failCount,
            filters = crawl.filters.sortedBy { it.seq }.map { FilterView.of(it) },
        )
    }
}

data class FilterView(
    val seq: Int,
    val op: FilterOp,
    val pattern: String,
    val field: FilterField,
) {
    companion object {
        fun of(filter: Filter) = FilterView(filter.seq, filter.op, filter.pattern, filter.field)
    }
}

data class Preview(
    val url: String,
    val total: Int,
    val items: List<ExtractedItem>,
)

data class HistoryView(
    val startedAt: ZonedDateTime,
    val status: CrawlStatus,
    val durationMs: Long,
    val itemCount: Int,
    val newCount: Int,
    val error: String?,
) {
    companion object {
        fun of(history: CrawlHistory) = HistoryView(history.startedAt, history.status, history.durationMs, history.itemCount, history.newCount, history.error)
    }
}

data class ValueView(
    val observedAt: ZonedDateTime,
    val value: BigDecimal?,
    val rawText: String,
) {
    companion object {
        fun of(value: CrawlValue) = ValueView(value.observedAt, value.numValue, value.rawText)
    }
}

data class TrackResult(
    val crawl: CrawlView,
    val value: ValueView?,
)

data class RegisterCrawl(
    val chatId: Long,
    val name: String,
    val url: String,
    val selector: String,
    val selectorType: SelectorType = SelectorType.CSS,
    val cron: String = DEFAULT_CRON,
    val notifyMode: NotifyMode = NotifyMode.NEW_ITEMS,
    val fetchMethod: FetchMethod = FetchMethod.HTTP,
) {
    companion object {
        const val DEFAULT_CRON = "10m"
    }
}

/** 등록한 크롤과 그때 본 항목 */
data class RegisteredCrawl(
    val crawl: CrawlView,
    val preview: Preview,
)
