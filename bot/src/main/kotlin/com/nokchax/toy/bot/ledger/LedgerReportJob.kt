package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.telegram.SendException
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.ledger.LedgerSummaryService
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.YearMonth

/** 매달 1일 아침에 지난달 결산을 보낸다. 그 달에 결제가 있는 채팅에만 */
@Component
class LedgerReportJob(
    private val summaryService: LedgerSummaryService,
    private val sender: TelegramSender,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}

    @Scheduled(cron = "\${toy.ledger.report-cron:0 0 9 1 * *}", zone = "Asia/Seoul")
    fun monthly() {
        sendReports(YearMonth.now(clock).minusMonths(1))
    }

    /** 보낸 채팅 수 */
    fun sendReports(month: YearMonth): Int {
        if (!sender.enabled) return 0
        return summaryService.chatsWithPayments(month).count { chatId ->
            try {
                sender.send(chatId, LedgerSummaryFormats.monthReport(summaryService.monthReport(chatId, month)))
                log.info { "ledger month report $month → chat=$chatId" }
                true
            } catch (e: SendException) {
                log.warn { "ledger month report $month chat=$chatId failed: ${e.message}" }
                false
            }
        }
    }
}
