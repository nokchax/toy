package com.nokchax.toy.external.web

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.crawl.service.CrawlService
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
import java.time.ZonedDateTime

/** 읽기 전용 페이지. 크롤 변경은 봇 명령이나 인터널 API · MCP 로 한다. */
@Controller
class PageController(
    private val crawlService: CrawlService,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @GetMapping("/")
    fun index(model: Model): String {
        model.addAttribute("crawls", crawlService.list(chatId))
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

    /** 없는 크롤 등 */
    @ExceptionHandler(BotException::class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    @ResponseBody
    fun notFound(e: BotException): String = e.message ?: "없음"

    /** 배포 후 살아 있는지 확인용. 로그인 없이 열린다. */
    @GetMapping("/health")
    @ResponseBody
    fun health() = mapOf("status" to "ok")

    companion object {
        private const val RECENT_VALUES = 10
    }
}

/** 값 추이 그래프 기간. days 가 null 이면 전체 */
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
