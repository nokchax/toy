package com.nokchax.toy.bot.ledger

import com.nokchax.toy.common.ledger.chat.LedgerChatService
import com.nokchax.toy.common.logging.inJob
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.ZonedDateTime

/** 최근 대화 기록(ledger_chat_messages)은 처리 방법을 고를 때 최근 20개만 쓰므로 14일이 지나면 지운다 */
@Component
class LedgerChatCleanupJob(
    private val chatService: LedgerChatService,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}

    @Scheduled(cron = "\${toy.ledger.chat-cleanup-cron:0 30 4 * * *}", zone = "Asia/Seoul")
    fun cleanUp() {
        inJob("ledger-chat-cleanup") {
            val deleted = chatService.deleteOlderThan(ZonedDateTime.now(clock).minusDays(KEEP_DAYS))
            if (deleted > 0) log.info { "지난 대화 ${deleted}개 지움" }
        }
    }

    companion object {
        private const val KEEP_DAYS = 14L
    }
}
