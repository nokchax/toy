package com.nokchax.toy.api.api

import com.nokchax.toy.common.domain.crawl.FetchMethod
import com.nokchax.toy.common.domain.crawl.FilterField
import com.nokchax.toy.common.domain.crawl.NotifyMode
import com.nokchax.toy.common.domain.crawl.SelectorType
import com.nokchax.toy.crawl.service.CrawlView
import com.nokchax.toy.crawl.service.Preview
import com.nokchax.toy.crawl.service.RegisterCrawl

const val DEFAULT_CRON = "10m"

data class PreviewRequest(
    val url: String,
    val selector: String,
    val selectorType: SelectorType = SelectorType.CSS,
    val fetchMethod: FetchMethod = FetchMethod.HTTP,
)

data class RegisterRequest(
    val name: String,
    val url: String,
    val selector: String,
    val selectorType: SelectorType = SelectorType.CSS,
    val cron: String = DEFAULT_CRON,
    val notifyMode: NotifyMode = NotifyMode.NEW_ITEMS,
    val fetchMethod: FetchMethod = FetchMethod.HTTP,
) {
    fun toCommand(chatId: Long) = RegisterCrawl(
        chatId = chatId,
        name = name,
        url = url,
        selector = selector,
        selectorType = selectorType,
        cron = cron,
        notifyMode = notifyMode,
        fetchMethod = fetchMethod,
    )
}

data class RegisterResponse(
    val crawl: CrawlView,
    val preview: Preview,
) {
    companion object {
        fun of(registered: Pair<CrawlView, Preview>) = RegisterResponse(crawl = registered.first, preview = registered.second)
    }
}

data class ActiveRequest(val active: Boolean)

data class CronRequest(val cron: String)

data class ModeRequest(val notifyMode: NotifyMode)

data class FetchMethodRequest(val fetchMethod: FetchMethod)

data class TrackValueRequest(val trackValue: Boolean)

data class FilterRequest(
    val op: String,
    val pattern: String,
    val field: FilterField = FilterField.TEXT,
)
