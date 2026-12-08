package com.nokchax.toy.external.web

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.crawl.service.CrawlService
import com.nokchax.toy.crawl.service.CrawlView
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseBody
import org.springframework.web.bind.annotation.ResponseStatus
import java.net.URI
import java.time.Clock
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

@Controller
class PageController(
    private val crawlService: CrawlService,
    private val calendarEvents: CalendarEvents,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @GetMapping("/")
    fun home() = "redirect:/ledger"

    @GetMapping("/crawls")
    fun crawls(model: Model): String {
        calendarEvents.prefetch()
        val crawls = crawlService.list(chatId)
        model.addAttribute("rows", crawls.map { CrawlRow.of(it) })
        model.addAttribute("activeCount", crawls.count { it.active })
        model.addAttribute("inactiveCount", crawls.count { !it.active })
        return "index"
    }

    @GetMapping("/crawls/{id}")
    fun crawl(@PathVariable id: Long, @RequestParam(required = false) range: String?, model: Model): String {
        val now = ZonedDateTime.now(clock)
        val selected = ValueRange.from(range)
        val values = crawlService.values(chatId, id, selected.days?.let { now.minusDays(it) })

        model.addAttribute("crawl", crawlService.get(chatId, id))
        model.addAttribute("history", crawlService.history(chatId, id))
        model.addAttribute("ranges", ValueRange.entries)
        model.addAttribute("range", selected)
        model.addAttribute("chart", ValueChart.of(values, now))
        model.addAttribute("recentValues", values.takeLast(RECENT_VALUES).asReversed().map { ValueRow.of(it) })
        return "crawl"
    }

    @ExceptionHandler(BotException::class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    @ResponseBody
    fun notFound(e: BotException): String = e.message ?: "없음"

    @GetMapping("/health")
    @ResponseBody
    fun health() = mapOf("status" to "ok")

    companion object {
        private const val RECENT_VALUES = 10
    }
}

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
        private val NEXT = DateTimeFormatter.ofPattern("MM-dd HH:mm")

        fun of(c: CrawlView): CrawlRow {
            val host = runCatching { URI(c.url).host }.getOrNull()?.removePrefix("www.") ?: c.url
            return CrawlRow(
                id = c.id,
                name = c.name,
                initial = c.name.trim().take(1).uppercase().ifEmpty { "?" },
                desc = listOf(host, c.cron, c.notifyMode.description).joinToString(" · "),
                active = c.active,
                status = when {
                    c.failCount > 0 -> "연속 실패 ${c.failCount}"
                    !c.active -> "꺼짐"
                    else -> c.nextRunAt?.let { "다음 ${it.format(NEXT)}" } ?: ""
                },
                failing = c.failCount > 0,
            )
        }
    }
}

enum class ValueRange(val key: String, val label: String, val days: Long?) {
    WEEK("7d", "7일", 7),
    MONTH("30d", "30일", 30),
    QUARTER("90d", "90일", 90),
    ALL("all", "전체", null),
    ;

    companion object {
        fun from(key: String?) = entries.firstOrNull { it.key == key } ?: MONTH
    }
}
