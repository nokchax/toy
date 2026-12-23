package com.nokchax.toy.api.api

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.crawl.FilterOp
import com.nokchax.toy.common.function.daysAgo
import com.nokchax.toy.crawl.engine.CrawlRunResult
import com.nokchax.toy.crawl.service.CrawlRegistrationService
import com.nokchax.toy.crawl.service.CrawlService
import com.nokchax.toy.crawl.service.CrawlValueService
import com.nokchax.toy.crawl.service.CrawlView
import com.nokchax.toy.crawl.service.HistoryView
import com.nokchax.toy.crawl.service.Preview
import com.nokchax.toy.crawl.service.TrackResult
import com.nokchax.toy.crawl.service.ValueView
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.Clock

@RestController
@RequestMapping("/api/crawls")
class CrawlApiController(
    private val crawlService: CrawlService,
    private val registrationService: CrawlRegistrationService,
    private val valueService: CrawlValueService,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @GetMapping
    fun list(): List<CrawlView> = crawlService.list(chatId)

    @GetMapping("/{id}")
    fun get(@PathVariable id: Long): CrawlView = crawlService.get(chatId, id)

    @GetMapping("/{id}/history")
    fun history(@PathVariable id: Long): List<HistoryView> = crawlService.history(chatId, id)

    @GetMapping("/{id}/values")
    fun values(@PathVariable id: Long, @RequestParam(required = false) days: Long?): List<ValueView> = valueService.values(chatId, id, days?.let { clock.daysAgo(it) })

    @PostMapping("/preview")
    fun preview(@RequestBody request: PreviewRequest): Preview = registrationService.preview(request.url, request.selector, request.selectorType, request.fetchMethod)

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun register(@RequestBody request: RegisterRequest): RegisterResponse = RegisterResponse.of(registrationService.register(request.toCommand(chatId)))

    @PostMapping("/{id}/run")
    fun run(@PathVariable id: Long): CrawlRunResult = crawlService.runNow(chatId, id)

    @PutMapping("/{id}/active")
    fun setActive(@PathVariable id: Long, @RequestBody request: ActiveRequest): CrawlView = crawlService.setActive(chatId, id, request.active)

    @PutMapping("/{id}/cron")
    fun changeCron(@PathVariable id: Long, @RequestBody request: CronRequest): CrawlView = crawlService.changeCron(chatId, id, request.cron)

    @PutMapping("/{id}/mode")
    fun changeMode(@PathVariable id: Long, @RequestBody request: ModeRequest): CrawlView = crawlService.changeMode(chatId, id, request.notifyMode)

    @PutMapping("/{id}/fetch-method")
    fun changeFetchMethod(@PathVariable id: Long, @RequestBody request: FetchMethodRequest): CrawlView = crawlService.changeFetchMethod(chatId, id, request.fetchMethod)

    @PutMapping("/{id}/track-value")
    fun changeTrackValue(@PathVariable id: Long, @RequestBody request: TrackValueRequest): TrackResult = valueService.changeTrackValue(chatId, id, request.trackValue)

    @PostMapping("/{id}/filters")
    fun addFilter(@PathVariable id: Long, @RequestBody request: FilterRequest): CrawlView = crawlService.addFilter(chatId, id, FilterOp.from(request.op), request.pattern, request.field)

    @DeleteMapping("/{id}/filters/{seq}")
    fun removeFilter(@PathVariable id: Long, @PathVariable seq: Int): CrawlView = crawlService.removeFilter(chatId, id, seq)

    @DeleteMapping("/{id}")
    fun delete(@PathVariable id: Long): Map<String, String> = mapOf("deleted" to crawlService.delete(chatId, id))
}
