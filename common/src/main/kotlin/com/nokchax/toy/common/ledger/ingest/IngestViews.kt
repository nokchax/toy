package com.nokchax.toy.common.ledger.ingest

import com.nokchax.toy.common.domain.ledger.LedgerParseStatus

enum class IngestResult {
    SAVED,
    DUPLICATE,
    EMPTY,
}

data class ReprocessResult(
    val processed: Int,
    val parsed: Int,
    val ignored: Int,
    val failed: Int,
) {
    companion object {
        fun of(statuses: List<LedgerParseStatus>) = ReprocessResult(
            processed = statuses.size,
            parsed = statuses.count { it == LedgerParseStatus.PARSED },
            ignored = statuses.count { it == LedgerParseStatus.IGNORED },
            failed = statuses.count { it == LedgerParseStatus.FAILED },
        )
    }
}
