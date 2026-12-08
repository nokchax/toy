package com.nokchax.toy.common.domain.crawl

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.math.BigDecimal
import java.time.ZonedDateTime

@Entity
@Table(name = "crawl_values")
class CrawlValue(
    @Column(nullable = false)
    val crawlId: Long,

    @Column(nullable = false)
    val observedAt: ZonedDateTime,

    @Column(precision = 18, scale = 2)
    val numValue: BigDecimal?,

    @Column(nullable = false, length = 1024)
    val rawText: String,
) : BaseEntity()
