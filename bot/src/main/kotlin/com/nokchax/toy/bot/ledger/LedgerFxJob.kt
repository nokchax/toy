package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.ledger.fx.LedgerFxService
import com.nokchax.toy.common.logging.inJob
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Component
class LedgerFxJob(
    private val fxService: LedgerFxService,
) {
    private val lock = ReentrantLock()

    @Scheduled(fixedDelayString = "\${toy.ledger.fx-retry-interval:1h}")
    fun sweep() {
        inJob("ledger-fx") { retryPending() }
    }

    fun retryPending(): Int = lock.withLock { fxService.convertPending() }
}
