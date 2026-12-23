package com.nokchax.toy.crawl.service

import com.nokchax.toy.common.domain.crawl.Crawl
import com.nokchax.toy.common.domain.crawl.FetchMethod
import com.nokchax.toy.common.domain.crawl.SelectorType
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.crawl.engine.CrawlRunner
import com.nokchax.toy.crawl.extract.ExtractedItem
import com.nokchax.toy.crawl.fetch.FetchException
import org.springframework.stereotype.Component

/** 사람이 시킨 자리에서 페이지를 한 번 읽는다. 읽지 못하면 이유를 말한다 */
@Component
class CrawlPageReader(private val runner: CrawlRunner) {
    fun read(crawl: Crawl, fetchMethod: FetchMethod = crawl.fetchMethod): List<ExtractedItem> = read(crawl.page.url, crawl.selector, crawl.selectorType, fetchMethod)

    fun read(url: String, selector: String, selectorType: SelectorType, fetchMethod: FetchMethod): List<ExtractedItem> {
        if (selector.isBlank()) botError("selector 가 비어있다옹")
        val items = try {
            runner.items(url, selector, selectorType, fetchMethod)
        } catch (e: FetchException) {
            botError("페이지를 가져오지 못했다옹: ${e.message}")
        }
        if (items.isEmpty()) botError("selector 에 걸리는 항목이 없다옹: $selector")
        return items
    }
}
