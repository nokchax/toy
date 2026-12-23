package com.nokchax.toy.api.mcp

import com.nokchax.toy.api.api.RegisterResponse
import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.crawl.FetchMethod
import com.nokchax.toy.common.domain.crawl.FilterField
import com.nokchax.toy.common.domain.crawl.FilterOp
import com.nokchax.toy.common.domain.crawl.NotifyMode
import com.nokchax.toy.common.domain.crawl.SelectorType
import com.nokchax.toy.common.function.daysAgo
import com.nokchax.toy.crawl.engine.CrawlRunResult
import com.nokchax.toy.crawl.service.CrawlRegistrationService
import com.nokchax.toy.crawl.service.CrawlService
import com.nokchax.toy.crawl.service.CrawlValueService
import com.nokchax.toy.crawl.service.CrawlView
import com.nokchax.toy.crawl.service.HistoryView
import com.nokchax.toy.crawl.service.Preview
import com.nokchax.toy.crawl.service.RegisterCrawl
import com.nokchax.toy.crawl.service.TrackResult
import com.nokchax.toy.crawl.service.ValueView
import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class CrawlTools(
    private val crawlService: CrawlService,
    private val registrationService: CrawlRegistrationService,
    private val valueService: CrawlValueService,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @McpTool(name = "list_crawls", description = "등록된 크롤 목록 (id, 이름, url, selector, 주기, 알림 모드, 상태, 필터)")
    fun listCrawls(): List<CrawlView> = crawlService.list(chatId)

    @McpTool(name = "get_crawl", description = "크롤 하나의 상세")
    fun getCrawl(@McpToolParam(description = "크롤 id") id: Long): CrawlView = crawlService.get(chatId, id)

    @McpTool(name = "crawl_history", description = "크롤의 최근 실행 기록 10개 (성공/실패, 실패 사유)")
    fun crawlHistory(@McpToolParam(description = "크롤 id") id: Long): List<HistoryView> = crawlService.history(chatId, id)

    @McpTool(name = "preview_crawl", description = "저장하지 않고 페이지를 가져와 selector 에 걸리는 항목을 미리 본다")
    fun previewCrawl(
        @McpToolParam(description = "페이지 url (http/https)") url: String,
        @McpToolParam(description = "항목을 고르는 CSS selector (xpath 면 selectorType 을 XPATH 로)") selector: String,
        @McpToolParam(description = "CSS 또는 XPATH. 기본 CSS", required = false) selectorType: SelectorType?,
        @McpToolParam(description = "가져오는 방법 HTTP(기본, HTML 만) / BROWSER(브라우저로 열어 JS 가 그린 내용까지, 느림)", required = false) fetchMethod: FetchMethod?,
    ): Preview = registrationService.preview(url, selector, selectorType ?: SelectorType.CSS, fetchMethod ?: FetchMethod.HTTP)

    @McpTool(name = "register_crawl", description = "크롤 등록. 지금 보이는 항목은 기준값으로 저장하고, 다음 실행부터 조건에 맞는 새 항목을 텔레그램으로 알린다")
    fun registerCrawl(
        @McpToolParam(description = "크롤 이름 (64자 이내)") name: String,
        @McpToolParam(description = "페이지 url (http/https)") url: String,
        @McpToolParam(description = "항목을 고르는 selector") selector: String,
        @McpToolParam(description = "CSS 또는 XPATH. 기본 CSS", required = false) selectorType: SelectorType?,
        @McpToolParam(description = "주기. 10m, 1h 같은 줄임말 또는 cron 식. 기본 10m", required = false) cron: String?,
        @McpToolParam(description = "알림 모드 NEW_ITEMS(새 항목) / CHANGED(결과가 바뀌면) / ALWAYS. 기본 NEW_ITEMS", required = false) notifyMode: NotifyMode?,
        @McpToolParam(description = "가져오는 방법 HTTP(기본, HTML 만) / BROWSER(브라우저로 열어 JS 가 그린 내용까지, 느림)", required = false) fetchMethod: FetchMethod?,
    ): RegisterResponse {
        val command = RegisterCrawl(
            chatId = chatId,
            name = name,
            url = url,
            selector = selector,
            selectorType = selectorType ?: SelectorType.CSS,
            cron = cron ?: RegisterCrawl.DEFAULT_CRON,
            notifyMode = notifyMode ?: NotifyMode.NEW_ITEMS,
            fetchMethod = fetchMethod ?: FetchMethod.HTTP,
        )
        return RegisterResponse.of(registrationService.register(command))
    }

    @McpTool(name = "run_crawl", description = "크롤을 지금 한 번 실행한다. 새 항목 알림은 텔레그램 봇이 보낸다")
    fun runCrawl(@McpToolParam(description = "크롤 id") id: Long): CrawlRunResult = crawlService.runNow(chatId, id)

    @McpTool(name = "set_crawl_active", description = "크롤 켜기/끄기")
    fun setCrawlActive(
        @McpToolParam(description = "크롤 id") id: Long,
        @McpToolParam(description = "true 면 켜기, false 면 끄기") active: Boolean,
    ): CrawlView = crawlService.setActive(chatId, id, active)

    @McpTool(name = "change_crawl_cron", description = "크롤 주기 변경")
    fun changeCrawlCron(
        @McpToolParam(description = "크롤 id") id: Long,
        @McpToolParam(description = "10m, 1h 같은 줄임말 또는 cron 식") cron: String,
    ): CrawlView = crawlService.changeCron(chatId, id, cron)

    @McpTool(name = "change_crawl_fetch_method", description = "가져오는 방법 변경. 바꾼 방법으로 다시 가져와 지금 보이는 항목을 기준값으로 잡는다 (바꾼 직후 기존 항목은 알리지 않음)")
    fun changeCrawlFetchMethod(
        @McpToolParam(description = "크롤 id") id: Long,
        @McpToolParam(description = "HTTP 또는 BROWSER") fetchMethod: FetchMethod,
    ): CrawlView = crawlService.changeFetchMethod(chatId, id, fetchMethod)

    @McpTool(
        name = "set_crawl_track_value",
        description = "값 추이 저장 켜기/끄기. 켜면 실행할 때마다 필터를 통과한 첫 항목의 숫자(가격 등)를 저장한다. 켤 때 지금 읽은 값을 돌려주므로 엉뚱한 숫자인지 확인한다",
    )
    fun setCrawlTrackValue(
        @McpToolParam(description = "크롤 id") id: Long,
        @McpToolParam(description = "true 면 켜기, false 면 끄기 (쌓인 값은 남는다)") trackValue: Boolean,
    ): TrackResult = valueService.changeTrackValue(chatId, id, trackValue)

    @McpTool(name = "crawl_values", description = "값 추이 (시각, 숫자 값, 원문). 시간 순서, 최대 5000개. value 가 null 이면 숫자가 없던 것 (품절 등)")
    fun crawlValues(
        @McpToolParam(description = "크롤 id") id: Long,
        @McpToolParam(description = "최근 며칠. 없으면 전체", required = false) days: Long?,
    ): List<ValueView> = valueService.values(chatId, id, days?.let { clock.daysAgo(it) })

    @McpTool(name = "add_crawl_filter", description = "필터 추가. 필터는 모두 통과해야 알린다 (AND)")
    fun addCrawlFilter(
        @McpToolParam(description = "크롤 id") id: Long,
        @McpToolParam(description = "contains, not_contains, equals, not_equals, starts_with, ends_with, regex") op: String,
        @McpToolParam(description = "비교할 값") pattern: String,
        @McpToolParam(description = "TEXT(항목 글자) 또는 URL. 기본 TEXT", required = false) field: FilterField?,
    ): CrawlView = crawlService.addFilter(chatId, id, FilterOp.from(op), pattern, field ?: FilterField.TEXT)

    @McpTool(name = "remove_crawl_filter", description = "필터 삭제")
    fun removeCrawlFilter(
        @McpToolParam(description = "크롤 id") id: Long,
        @McpToolParam(description = "필터 번호 (get_crawl 의 filters[].seq)") seq: Int,
    ): CrawlView = crawlService.removeFilter(chatId, id, seq)

    @McpTool(name = "change_crawl_notify_mode", description = "알림 모드 변경: NEW_ITEMS(처음 보는 항목) · CHANGED(결과가 바뀌면) · ALWAYS(실행할 때마다)")
    fun changeCrawlNotifyMode(
        @McpToolParam(description = "크롤 id") id: Long,
        @McpToolParam(description = "NEW_ITEMS / CHANGED / ALWAYS") notifyMode: NotifyMode,
    ): CrawlView = crawlService.changeMode(chatId, id, notifyMode)

    @McpTool(name = "delete_crawl", description = "크롤을 지운다 (실행 기록 · 본 항목 · 값 추이까지). 되돌릴 수 없다. 사람이 지워 달라고 했을 때만 부른다")
    fun deleteCrawl(@McpToolParam(description = "크롤 id") id: Long): String = "${crawlService.delete(chatId, id)} 을(를) 지웠다옹"
}
