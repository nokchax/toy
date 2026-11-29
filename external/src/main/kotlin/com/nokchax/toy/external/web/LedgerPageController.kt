package com.nokchax.toy.external.web

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.ledger.CategoryShare
import com.nokchax.toy.common.ledger.LedgerQueryService
import com.nokchax.toy.common.ledger.LedgerSummaryService
import com.nokchax.toy.common.ledger.MonthReport
import com.nokchax.toy.common.ledger.TransactionView
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import java.math.BigDecimal
import java.time.Clock
import java.time.YearMonth
import java.time.ZonedDateTime
import kotlin.math.roundToInt

/** 가계부 화면 (읽기 전용): 한 달 합계 · 최근 6개월 막대 · 분류별 · 많이 쓴 곳 · 결제 목록. 고치는 건 텔레그램에서 한다 */
@Controller
class LedgerPageController(
    private val summaryService: LedgerSummaryService,
    private val queryService: LedgerQueryService,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @GetMapping("/ledger")
    fun ledger(@RequestParam(required = false) month: String?, model: Model): String {
        val current = YearMonth.now(clock)
        val selected = month?.let { runCatching { YearMonth.parse(it) }.getOrNull() }?.takeIf { !it.isAfter(current) } ?: current
        val report = summaryService.monthReport(chatId, selected)

        val from = selected.atDay(1).atStartOfDay(clock.zone)
        val to = from.plusMonths(1)
        val transactions = queryService.transactions(chatId, from).filter { it.paidAt.isBefore(to) }

        model.addAttribute("month", selected)
        model.addAttribute("title", "${selected.year}년 ${selected.monthValue}월")
        model.addAttribute("prevMonth", selected.minusMonths(1).toString())
        model.addAttribute("nextMonth", selected.plusMonths(1).takeIf { !it.isAfter(current) }?.toString())
        model.addAttribute("stats", MonthStats.of(report))
        model.addAttribute("chart", MonthlyChart.of(summaryService.monthlyTotals(chatId, selected, CHART_MONTHS), selected))
        model.addAttribute("shares", report.categories.map { ShareRow.of(it) })
        model.addAttribute("merchants", report.topMerchants.map { MerchantRow(it.merchant, "${it.amount.number()}원", it.count) })
        model.addAttribute("rows", transactions.map { LedgerRow.of(it) })
        return "ledger"
    }

    companion object {
        private const val CHART_MONTHS = 6
    }
}

/** 고른 달 합계와 지난달 비교 */
data class MonthStats(
    val total: String,
    val count: Int,
    val dailyAverage: String,
    val previous: String,
    /** "+14%" · "-3%". 지난달이 0이면 null */
    val change: String?,
    val up: Boolean,
    val unconverted: Int,
) {
    companion object {
        fun of(r: MonthReport): MonthStats {
            val prev = r.previous.amount
            val diff = r.total.amount - prev
            val percent = if (prev.signum() > 0) (diff.toDouble() / prev.toDouble() * 100).roundToInt() else null
            return MonthStats(
                total = "${r.total.amount.number()}원",
                count = r.total.count,
                dailyAverage = "${r.dailyAverage.number()}원",
                previous = "${prev.number()}원",
                change = percent?.let { if (it > 0) "+$it%" else "$it%" },
                up = diff.signum() > 0,
                unconverted = r.total.unconverted,
            )
        }
    }
}

/** 분류 한 줄: 막대 너비(%)는 가장 큰 분류 대비가 아니라 전체 대비 */
data class ShareRow(
    val major: String,
    val amount: String,
    val percent: Int,
    val barStyle: String,
    val minors: String,
) {
    companion object {
        fun of(share: CategoryShare): ShareRow {
            val percent = (share.ratio * 100).roundToInt()
            return ShareRow(
                major = share.major,
                amount = "${share.amount.number()}원",
                percent = percent,
                barStyle = "width: ${percent.coerceIn(0, 100)}%",
                minors = share.minors.joinToString(" · ") { "${it.minor} ${it.amount.number()}원" },
            )
        }
    }
}

data class MerchantRow(val merchant: String, val amount: String, val count: Int)

/** 결제 목록 한 줄 */
data class LedgerRow(
    val paidAt: ZonedDateTime,
    val merchant: String,
    val amount: String,
    /** 외화면 "≈7,342원" */
    val krw: String?,
    val category: String,
    val items: String,
    val paymentMethod: String,
    val canceled: Boolean,
    val waiting: Boolean,
) {
    companion object {
        fun of(t: TransactionView) = LedgerRow(
            paidAt = t.paidAt,
            merchant = t.merchant ?: "(가맹점 모름)",
            amount = money(t.amount, t.currency),
            krw = t.amountKrw?.takeIf { t.currency != "KRW" }?.let { "≈${it.number()}원" },
            category = t.category?.label ?: "-",
            items = when {
                t.items.isNotEmpty() -> t.items.joinToString(", ") { if (it.quantity > 1) "${it.name} ×${it.quantity}" else it.name }
                else -> t.answer ?: ""
            },
            paymentMethod = t.paymentMethod ?: "",
            canceled = t.canceledAt != null,
            waiting = t.questionStatus == LedgerQuestionStatus.WAITING || t.questionStatus == LedgerQuestionStatus.ASKED,
        )

        private fun money(amount: BigDecimal, currency: String) = if (currency == "KRW") "${amount.number()}원" else "${amount.number()} $currency"
    }
}
