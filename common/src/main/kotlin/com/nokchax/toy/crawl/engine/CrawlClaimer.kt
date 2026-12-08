package com.nokchax.toy.crawl.engine

import com.nokchax.toy.common.domain.crawl.CrawlRepository
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.ZonedDateTime

@Component
class CrawlClaimer(
    private val crawlRepository: CrawlRepository,
) {
    @Transactional
    fun claimDue(now: ZonedDateTime): List<Long> = crawlRepository.findDue(now).filter { crawl ->
        crawlRepository.claim(crawl.id, now, crawl.nextRunAfter(now)) == 1
    }.map { it.id }
}
