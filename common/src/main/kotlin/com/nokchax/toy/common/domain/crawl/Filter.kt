package com.nokchax.toy.common.domain.crawl

import com.nokchax.toy.common.domain.BaseEntity
import jakarta.persistence.*

@Entity
@Table(name = "crawl_filters")
class Filter(
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "crawl_id")
    val crawl: Crawl,

    @Column(nullable = false)
    val seq: Int,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    val op: FilterOp,

    @Column(nullable = false, length = 256)
    val pattern: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    val field: FilterField = FilterField.TEXT,
) : BaseEntity() {

    fun matches(text: String, url: String?): Boolean {
        val value = when (field) {
            FilterField.TEXT -> text
            FilterField.URL -> url ?: ""
        }
        return op.matches(value, pattern)
    }
}
