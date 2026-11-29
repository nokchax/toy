package com.nokchax.toy.crawl.service

import com.nokchax.toy.common.domain.crawl.*
import com.nokchax.toy.crawl.extract.ExtractedItem
import java.math.BigDecimal
import java.time.ZonedDateTime

/** 트랜잭션 밖(텔레그램 핸들러, MCP)으로 내보내는 읽기 전용 모델 */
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
            filters = crawl.filters.sortedBy { it.seq }.map { FilterView(it.seq, it.op, it.pattern, it.field) },
        )
    }
}

data class FilterView(
    val seq: Int,
    val op: FilterOp,
    val pattern: String,
    val field: FilterField,
)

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
)

/** 값 추이의 값 하나. value 가 null 이면 숫자를 못 읽은 것 (품절 등) */
data class ValueView(
    val observedAt: ZonedDateTime,
    val value: BigDecimal?,
    val rawText: String,
) {
    companion object {
        fun of(value: CrawlValue) = ValueView(value.observedAt, value.numValue, value.rawText)
    }
}

/** 값 추이를 켜거나 끈 결과. 켰으면 지금 읽은 값을 함께 준다 */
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
    val cron: String = "10m",
    val notifyMode: NotifyMode = NotifyMode.NEW_ITEMS,
    val fetchMethod: FetchMethod = FetchMethod.HTTP,
)
