package com.nokchax.toy.crawl.service

import com.nokchax.toy.common.domain.crawl.CrawlRepository
import com.nokchax.toy.common.domain.crawl.CrawlValueRepository
import com.nokchax.toy.common.exception.botError
import com.nokchax.toy.common.function.now
import com.nokchax.toy.crawl.engine.applyFilters
import com.nokchax.toy.crawl.engine.toValue
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** 값 추이: 실행마다 필터를 통과한 첫 항목의 숫자를 쌓는다 */
@Service
class CrawlValueService(
    private val crawlRepository: CrawlRepository,
    private val valueRepository: CrawlValueRepository,
    private val pageReader: CrawlPageReader,
    private val transaction: TransactionTemplate,
    private val clock: Clock,
) {
    fun values(chatId: Long, id: Long, since: ZonedDateTime? = null): List<ValueView> {
        crawlRepository.load(chatId, id)
        return valueRepository.findTop5000ByCrawlIdAndObservedAtGreaterThanEqualOrderByObservedAtDesc(id, since ?: LONG_AGO)
            .asReversed()
            .map { ValueView.of(it) }
    }

    fun changeTrackValue(chatId: Long, id: Long, track: Boolean): TrackResult = if (track) startTracking(chatId, id) else stopTracking(chatId, id)

    /** 켜는 자리에서 한 번 읽어 첫 값을 남긴다 */
    private fun startTracking(chatId: Long, id: Long): TrackResult {
        val crawl = crawlRepository.load(chatId, id)
        val first = pageReader.read(crawl).applyFilters(crawl.filters).firstOrNull() ?: botError("필터를 통과한 항목이 없어서 읽을 값이 없다옹")

        return transaction.execute {
            val target = crawlRepository.load(chatId, id)
            target.changeTrackValue(true)
            val value = valueRepository.save(first.toValue(target.id, clock.now()))
            crawlRepository.flush()
            TrackResult(CrawlView.of(target), ValueView.of(value))
        }
    }

    private fun stopTracking(chatId: Long, id: Long): TrackResult = transaction.execute {
        val crawl = crawlRepository.load(chatId, id)
        crawl.changeTrackValue(false)
        crawlRepository.flush()
        TrackResult(CrawlView.of(crawl), null)
    }

    companion object {
        private val LONG_AGO = ZonedDateTime.of(2000, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC)
    }
}
