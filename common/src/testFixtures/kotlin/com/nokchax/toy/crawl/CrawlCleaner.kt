package com.nokchax.toy.crawl

import com.nokchax.toy.common.domain.crawl.CrawlHistoryRepository
import com.nokchax.toy.common.domain.crawl.CrawlItemRepository
import com.nokchax.toy.common.domain.crawl.CrawlRepository
import com.nokchax.toy.common.domain.crawl.CrawlValueRepository
import com.nokchax.toy.common.domain.crawl.PageRepository
import org.springframework.stereotype.Component

/** 테스트가 남긴 크롤과 그 기록을 비운다 */
@Component
class CrawlCleaner(
    valueRepository: CrawlValueRepository,
    historyRepository: CrawlHistoryRepository,
    itemRepository: CrawlItemRepository,
    crawlRepository: CrawlRepository,
    pageRepository: PageRepository,
) {
    private val repositories = listOf(valueRepository, historyRepository, itemRepository, crawlRepository, pageRepository)

    fun clear() = repositories.forEach { it.deleteAll() }
}
