package com.nokchax.toy.common.domain.crawl

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.math.BigDecimal
import java.time.ZonedDateTime

/** 값 추이를 켠 크롤이 실행할 때마다 남기는 값 하나 (가격 등) */
@Entity
@Table(name = "crawl_values")
class CrawlValue(
    @Column(nullable = false)
    val crawlId: Long,

    @Column(nullable = false)
    val observedAt: ZonedDateTime,

    /** 원문에서 읽은 숫자. 숫자가 없으면 null (품절 등) */
    @Column(precision = 18, scale = 2)
    val numValue: BigDecimal?,

    @Column(nullable = false, length = 1024)
    val rawText: String,
) : BaseEntity()
