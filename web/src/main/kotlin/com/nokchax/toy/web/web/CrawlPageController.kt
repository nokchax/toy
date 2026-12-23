package com.nokchax.toy.web.web

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.function.now
import com.nokchax.toy.crawl.service.CrawlService
import com.nokchax.toy.crawl.service.CrawlValueService
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseBody
import org.springframework.web.bind.annotation.ResponseStatus
import java.time.Clock

@Controller
class CrawlPageController(
    private val crawlService: CrawlService,
    private val valueService: CrawlValueService,
    private val calendarEvents: CalendarEvents,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @GetMapping("/crawls")
    fun crawls(model: Model): String {
        calendarEvents.prefetch()
        val crawls = crawlService.list(chatId)
        val (active, inactive) = crawls.partition { it.active }
        model.addAttribute("rows", crawls.map { CrawlRow.of(it) })
        model.addAttribute("activeCount", active.size)
        model.addAttribute("inactiveCount", inactive.size)
        return "index"
    }

    @GetMapping("/crawls/{id}")
    fun crawl(@PathVariable id: Long, @RequestParam(required = false) range: String?, model: Model): String {
        val now = clock.now()
        val selected = ValueRange.from(range)
        val values = valueService.values(chatId, id, selected.since(now))

        model.addAttribute("crawl", crawlService.get(chatId, id))
        model.addAttribute("history", crawlService.history(chatId, id))
        model.addAttribute("ranges", ValueRange.entries)
        model.addAttribute("range", selected)
        model.addAttribute("chart", ValueChart.of(values, now))
        model.addAttribute("recentValues", ValueRow.newestFirst(values))
        return "crawl"
    }

    @ExceptionHandler(BotException::class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    @ResponseBody
    fun notFound(e: BotException): String = e.message ?: "없음"
}
