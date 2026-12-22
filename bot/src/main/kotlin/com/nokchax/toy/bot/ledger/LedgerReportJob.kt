package com.nokchax.toy.bot.ledger

import com.nokchax.toy.bot.telegram.SendException
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.function.thisMonth
import com.nokchax.toy.common.function.today
import com.nokchax.toy.common.ledger.summary.LedgerSummaryService
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.inJob
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.YearMonth

@Component
class LedgerReportJob(
    private val summaryService: LedgerSummaryService,
    private val sender: TelegramSender,
    private val clock: Clock,
) {
    private val log = KotlinLogging.logger {}

    @Scheduled(cron = "\${toy.ledger.report-cron:0 0 9 1 * *}", zone = "Asia/Seoul")
    fun monthly() {
        inJob("ledger-report") { sendReports(clock.thisMonth().minusMonths(1)) }
    }

    fun sendReports(month: YearMonth): Int {
        if (!sender.enabled) return 0
        return summaryService.chatsWithPayments(month).count { chatId -> withLogFields(LogFields.CHAT_ID to chatId) { send(chatId, month) } }
    }

    private fun send(chatId: Long, month: YearMonth): Boolean = try {
        sender.send(chatId, LedgerSummaryFormats.monthReport(summaryService.monthReport(chatId, month, clock.today())))
        log.info { "$month 결산 보냄" }
        true
    } catch (e: SendException) {
        log.warn { "$month 결산 발송 실패: ${e.message}" }
        false
    }
}
