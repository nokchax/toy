package com.nokchax.toy.crawl.service

import com.nokchax.toy.common.domain.crawl.Crawl
import com.nokchax.toy.common.domain.crawl.CrawlItemRepository
import com.nokchax.toy.common.domain.crawl.CrawlRepository
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.crawl.engine.applyFilters
import com.nokchax.toy.crawl.engine.saveUnseen
import com.nokchax.toy.crawl.extract.ExtractedItem
import com.nokchax.toy.crawl.extract.resultHash
import com.nokchax.toy.crawl.extract.snapshot
import java.time.ZonedDateTime

/** 그 채팅이 등록한 크롤만 찾는다 */
internal fun CrawlRepository.load(chatId: Long, id: Long): Crawl = findWithPageById(id)?.takeIf { it.chatId == chatId } ?: botError("${id}번 크롤이 없다옹")

/** 지금 보이는 항목은 이미 본 것으로 친다 */
internal fun CrawlItemRepository.saveBaseline(crawl: Crawl, items: List<ExtractedItem>, now: ZonedDateTime) {
    saveUnseen(crawl.id, items)
    val passed = items.applyFilters(crawl.filters)
    crawl.markBaseline(now, passed.resultHash(), passed.snapshot())
}
