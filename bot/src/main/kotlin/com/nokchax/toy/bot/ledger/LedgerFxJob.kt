package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.ledger.fx.LedgerFxService
import com.nokchax.toy.common.logging.inJob
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 외화 결제는 받을 때 바로 환산한다 (LedgerIngestService). 이 작업은 그때 환율 API 가 실패해
 * 비어 있는 것만 가끔 다시 환산한다. 평소에는 할 일이 없다.
 */
@Component
class LedgerFxJob(
    private val fxService: LedgerFxService,
) {
    private val lock = ReentrantLock()

    @Scheduled(fixedDelayString = "\${toy.ledger.fx-retry-interval:1h}")
    fun sweep() {
        inJob("ledger-fx") { retryPending() }
    }

    /** 환산한 결제 수 */
    fun retryPending(): Int = lock.withLock { fxService.convertPending() }
}
