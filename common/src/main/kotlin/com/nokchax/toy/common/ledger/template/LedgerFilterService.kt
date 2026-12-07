package com.nokchax.toy.common.ledger.template

import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilter
import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterRepository
import com.nokchax.toy.common.domain.ledger.LedgerNotificationFilterType
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class LedgerFilterService(
    private val filterRepository: LedgerNotificationFilterRepository,
) {
    @Transactional(readOnly = true)
    fun filters(): List<FilterView> = filterRepository.findAllByOrderById().map(FilterView::of)

    /** 필터의 값 목록을 바꾼다. 빈 목록이면 그 필터를 지운다 (지운 필터는 null) */
    @Transactional
    fun setFilter(type: LedgerNotificationFilterType, values: List<String>): FilterView? {
        val cleaned = values.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val filter = filterRepository.findFirstByType(type)
        if (cleaned.isEmpty()) return remove(filter)
        if (cleaned.joinToString("\n").length > LedgerNotificationFilter.VALUES_LENGTH) throw InvalidFilterException.tooManyValues()
        val saved = filter?.apply { change(cleaned) } ?: filterRepository.save(LedgerNotificationFilter(type, cleaned.joinToString("\n")))
        return FilterView.of(saved)
    }

    private fun remove(filter: LedgerNotificationFilter?): FilterView? {
        filter?.let { filterRepository.delete(it) }
        return null
    }
}
