package com.nokchax.toy.crawl.engine

import com.nokchax.toy.common.domain.crawl.Filter
import com.nokchax.toy.crawl.extract.ExtractedItem

fun List<ExtractedItem>.applyFilters(filters: List<Filter>): List<ExtractedItem> {
    val ordered = filters.sortedBy { it.seq }
    return filter { item -> ordered.all { it.matches(item.text, item.url) } }
}
