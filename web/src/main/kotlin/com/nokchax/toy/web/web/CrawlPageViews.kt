package com.nokchax.toy.web.web

import com.nokchax.toy.common.function.initial
import com.nokchax.toy.crawl.service.CrawlView
import com.nokchax.toy.crawl.service.ValueView
import java.net.URI
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

data class CrawlRow(
    val id: Long,
    val name: String,
    val initial: String,
    val desc: String,
    val active: Boolean,
    val status: String,
    val failing: Boolean,
) {
    companion object {
        fun of(crawl: CrawlView) = CrawlRow(
            id = crawl.id,
            name = crawl.name,
            initial = crawl.name.initial().uppercase(),
            desc = listOf(host(crawl.url), crawl.cron, crawl.notifyMode.description).joinToString(" · "),
            active = crawl.active,
            status = status(crawl),
            failing = crawl.failCount > 0,
        )

        private fun host(url: String): String = runCatching { URI(url).host }.getOrNull()?.removePrefix("www.") ?: url

        private fun status(crawl: CrawlView): String {
            if (crawl.failCount > 0) return "연속 실패 ${crawl.failCount}"
            if (!crawl.active) return "꺼짐"
            return crawl.nextRunAt?.let { "다음 ${it.format(NEXT_RUN)}" }.orEmpty()
        }

        private val NEXT_RUN = DateTimeFormatter.ofPattern("MM-dd HH:mm")
    }
}

data class ValueRow(val observedAt: ZonedDateTime, val label: String, val rawText: String) {
    companion object {
        fun newestFirst(values: List<ValueView>): List<ValueRow> = values.takeLast(SHOWN).asReversed().map { of(it) }

        private fun of(value: ValueView) = ValueRow(value.observedAt, value.value.numberOrDash(), value.rawText)

        private const val SHOWN = 10
    }
}

enum class ValueRange(val key: String, val label: String, private val days: Long?) {
    WEEK("7d", "7일", 7),
    MONTH("30d", "30일", 30),
    QUARTER("90d", "90일", 90),
    ALL("all", "전체", null),
    ;

    /** 전체면 null */
    fun since(now: ZonedDateTime): ZonedDateTime? = days?.let { now.minusDays(it) }

    companion object {
        fun from(key: String?): ValueRange = entries.firstOrNull { it.key == key } ?: MONTH
    }
}
