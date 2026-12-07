package com.nokchax.toy.external.web

import com.nokchax.toy.common.config.ToyProperties
import com.nokchax.toy.common.domain.ledger.LedgerQuestionStatus
import com.nokchax.toy.common.ledger.item.ItemView
import com.nokchax.toy.common.ledger.query.LedgerQueryService
import com.nokchax.toy.common.ledger.query.TransactionView
import com.nokchax.toy.common.ledger.summary.CategoryShare
import com.nokchax.toy.common.ledger.summary.LedgerSummaryService
import com.nokchax.toy.common.ledger.summary.MinorShare
import com.nokchax.toy.common.ledger.summary.MonthBreakdown
import com.nokchax.toy.common.ledger.summary.MonthReport
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 가계부 화면 (읽기 전용): 한 달 합계 · 분류별 비중 (태그 줄 + 태그 안 붙은 분류 줄) · 달력 · 날짜별 결제 · 달마다 합계. 고치는 건 텔레그램에서 한다.
 * 템플릿에서 계산하지 않도록 보여 줄 글자 · 막대 너비를 여기서 만든다.
 */
@Controller
class LedgerPageController(
    private val summaryService: LedgerSummaryService,
    private val queryService: LedgerQueryService,
    private val calendarEvents: CalendarEvents,
    private val clock: Clock,
    toyProperties: ToyProperties,
) {
    private val chatId = toyProperties.ownerChatId

    @GetMapping("/ledger")
    fun ledger(@RequestParam(required = false) month: String?, model: Model): String {
        // 캘린더 탭으로 밀어 넘길 때 바로 보이게 이번 달 일정을 뒤에서 받아 둔다
        calendarEvents.prefetch()
        val current = YearMonth.now(clock)
        val selected = month?.let { runCatching { YearMonth.parse(it) }.getOrNull() }?.takeIf { !it.isAfter(current) } ?: current
        val report = summaryService.monthReport(chatId, selected)

        val from = selected.atDay(1).atStartOfDay(clock.zone)
        val to = from.plusMonths(1)
        val transactions = queryService.transactions(chatId, from).filter { it.paidAt.isBefore(to) }
        val rows = transactions.map { LedgerRow.of(it) }

        model.addAttribute("title", "${selected.year}년 ${selected.monthValue}월")
        model.addAttribute("prevMonth", selected.minusMonths(1).toString())
        model.addAttribute("nextMonth", selected.plusMonths(1).takeIf { !it.isAfter(current) }?.toString())
        model.addAttribute("stats", MonthStats.of(report))
        // 분류 요약: 위에 태그 줄, 아래에 태그가 붙지 않은 결제만의 분류 줄. 비율 · 막대는 둘 다 이 달 합계 대비
        model.addAttribute("shares", ShareRow.untagged(transactions, report.total.amount))
        model.addAttribute("tagRows", TagRow.of(transactions, report.total.amount))
        model.addAttribute("tagStackStyle", TagRow.stackStyle(transactions, report.total.amount))
        model.addAttribute("calendar", LedgerCalendar.of(selected, transactions, LocalDate.now(clock)))
        val firstDays = DayGroup.of(rows.take(FIRST_ROWS))
        model.addAttribute("days", firstDays)
        // 한 날이 처음 목록과 "더 보기" 에 나뉘면 달력에서 갈 자리(id)는 앞쪽에만 둔다
        model.addAttribute("moreDays", DayGroup.of(rows.drop(FIRST_ROWS), linkedBefore = firstDays.lastOrNull()?.date))
        model.addAttribute("moreCount", (rows.size - FIRST_ROWS).coerceAtLeast(0))
        val breakdown = summaryService.monthlyBreakdown(chatId, selected, MONTHS)
        model.addAttribute("months", MonthRow.of(breakdown, selected))
        // 통계에서 뺄 분류를 고르면 브라우저(ledger.js)가 이것으로 다시 계산한다. 하루 평균은 MonthReport 와 같은 날 수로 나눈다
        val days = if (selected == current) LocalDate.now(clock).dayOfMonth else selected.lengthOfMonth()
        model.addAttribute("statsData", JSON.writeValueAsString(StatsData.of(breakdown, days, StatsData.tagged(transactions))))
        return "ledger"
    }

    companion object {
        private val JSON = JsonMapper.builder().build()
        private const val MONTHS = 6

        /** 처음에 보여 줄 결제 수. 나머지는 "더 보기" 로 편다 */
        private const val FIRST_ROWS = 20
    }
}

/** 고른 달 합계와 지난달 비교 */
data class MonthStats(
    val total: String,
    val count: Int,
    val dailyAverage: String,
    val previous: String,
    /** "64,140원 더 썼어요 (▲12%)". 지난달이 0이면 null */
    val change: String?,
    val up: Boolean,
    val unconverted: Int,
) {
    companion object {
        fun of(r: MonthReport): MonthStats {
            val prev = r.previous.amount
            val diff = r.total.amount - prev
            val change = if (prev.signum() > 0) {
                val percent = (diff.abs().toDouble() / prev.toDouble() * 100).roundToInt()
                when {
                    diff.signum() > 0 -> "${diff.number()}원 더 썼어요 (▲$percent%)"
                    diff.signum() < 0 -> "${diff.abs().number()}원 덜 썼어요 (▼$percent%)"
                    else -> "똑같이 썼어요"
                }
            } else {
                null
            }
            return MonthStats(
                total = "${r.total.amount.number()}원",
                count = r.total.count,
                dailyAverage = "${r.dailyAverage.number()}원",
                previous = "${prev.number()}원",
                change = change,
                up = diff.signum() > 0,
                unconverted = r.total.unconverted,
            )
        }
    }
}

/** 분류 한 줄. colorClass 는 순서대로 c1 ~ c5 (같은 색 계열의 진하기), 다섯째는 "그 외" */
data class ShareRow(
    val major: String,
    val minors: String,
    val amount: String,
    val percent: Int,
    val widthStyle: String,
    val colorClass: String,
) {
    companion object {
        private const val SHOWN = 4

        fun top(shares: List<CategoryShare>): List<ShareRow> {
            val shown = shares.take(SHOWN).mapIndexed { i, s -> row(s.major, s.minors.joinToString(" · ") { it.minor }, s.amount, s.ratio, i) }
            val rest = shares.drop(SHOWN)
            if (rest.isEmpty()) return shown
            return shown + row("그 외", rest.joinToString(" · ") { it.major }, rest.sumOf { it.amount }, rest.sumOf { it.ratio }, SHOWN)
        }

        /**
         * 태그가 하나도 붙지 않은 결제만으로 낸 분류 줄. 태그 붙은 결제는 위 태그 줄로 따로 보이므로 분류 합계에서 뺀다.
         * 취소 · 환산 전 외화는 분류 요약과 같이 빼고, 비율은 이 달 합계(태그 붙은 것 포함) 대비
         */
        fun untagged(transactions: List<TransactionView>, monthTotal: BigDecimal): List<ShareRow> {
            val rows = counted(transactions).filter { it.tags.isEmpty() }
            fun List<TransactionView>.sum() = fold(BigDecimal.ZERO) { a, t -> a + t.amountKrw!! }
            val shares = rows.groupBy { it.category?.major ?: LedgerSummaryService.UNCATEGORIZED }
                .map { (major, list) ->
                    CategoryShare(
                        major = major,
                        amount = list.sum(),
                        ratio = if (monthTotal.signum() > 0) list.sum().toDouble() / monthTotal.toDouble() else 0.0,
                        minors = list.filter { it.category?.minor != null }.groupBy { it.category!!.minor!! }
                            .map { (minor, minorRows) -> MinorShare(minor, minorRows.sum()) }
                            .sortedByDescending { it.amount },
                    )
                }
                .filter { it.amount.signum() > 0 }
                .sortedByDescending { it.amount }
            return top(shares)
        }

        private fun row(major: String, minors: String, amount: BigDecimal, ratio: Double, index: Int): ShareRow {
            val percent = (ratio * 100).roundToInt()
            return ShareRow(major, minors, "${amount.number()}원", percent, "width: ${(ratio * 100).coerceIn(0.0, 100.0)}%", "c${index + 1}")
        }
    }
}

/** 분류 요약 · 태그 줄에 드는 결제: 취소된 것과 환산 전 외화는 뺀다 (LedgerSummaryService 합계와 같다) */
private fun counted(transactions: List<TransactionView>) = transactions.filter { it.canceledAt == null && it.amountKrw != null }

/**
 * 분류 요약 맨 위의 태그 한 줄: 이 달 결제 중 그 태그가 붙은 것의 합계 (많이 쓴 태그부터).
 * 태그가 붙은 결제는 아래 분류 줄에서 빠진다 (ShareRow.untagged). 합계는 분류 요약과 같이 취소 · 환산 전 외화를 뺀다.
 * 한 결제에 태그가 여럿이면 태그마다 들어가서 (분류에서는 한 번만 빠진다) 비율을 더하면 100% 를 넘을 수 있다.
 * percent · 막대는 이 달 합계 대비, anchor 는 결제 내역을 그 태그만 남길 주소 ("t-공주여행", ledger.js 가 읽는다)
 */
data class TagRow(
    val name: String,
    val count: Int,
    val amount: String,
    val percent: Int,
    val widthStyle: String,
    val anchor: String,
) {
    companion object {
        /** 분류 비중 막대 맨 앞의 태그 몫 (태그 붙은 결제를 한 번씩 더한 합계, 이 달 합계 대비). 태그 붙은 결제가 없으면 null */
        fun stackStyle(transactions: List<TransactionView>, monthTotal: BigDecimal): String? {
            val tagged = counted(transactions).filter { it.tags.isNotEmpty() }
            if (tagged.isEmpty() || monthTotal.signum() <= 0) return null
            val ratio = (tagged.fold(BigDecimal.ZERO) { a, t -> a + t.amountKrw!! }.toDouble() / monthTotal.toDouble()).coerceIn(0.0, 1.0)
            return "width: ${ratio * 100}%"
        }

        fun of(transactions: List<TransactionView>, monthTotal: BigDecimal): List<TagRow> = counted(transactions).flatMap { t -> t.tags.distinct().map { it to t.amountKrw!! } }
            .groupBy({ it.first }, { it.second })
            .map { (name, amounts) -> Triple(name, amounts.size, amounts.fold(BigDecimal.ZERO, BigDecimal::add)) }
            .sortedWith(compareByDescending<Triple<String, Int, BigDecimal>> { it.third }.thenBy { it.first })
            .map { (name, count, amount) ->
                val ratio = if (monthTotal.signum() > 0) (amount.toDouble() / monthTotal.toDouble()).coerceIn(0.0, 1.0) else 0.0
                TagRow(name, count, "${amount.number()}원", (ratio * 100).roundToInt(), "width: ${ratio * 100}%", "t-$name")
            }
    }
}

/**
 * 날짜 하나에 묶은 결제 ("11월 29일 토요일"). date 는 "2026-11-29" (달력 칸의 data-date 와 같다).
 * anchor 는 달력에서 눌렀을 때 갈 자리 ("d-2026-11-29"), 앞에서 이미 같은 날을 보였으면 null
 */
data class DayGroup(val label: String, val date: String, val anchor: String?, val rows: List<LedgerRow>) {
    companion object {
        fun of(rows: List<LedgerRow>, linkedBefore: String? = null): List<DayGroup> = rows.groupBy { it.paidAt.toLocalDate() }.map { (date, list) ->
            val label = "${date.monthValue}월 ${date.dayOfMonth}일 ${date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.KOREAN)}"
            DayGroup(label, date.toString(), "d-$date".takeIf { date.toString() != linkedBefore }, list)
        }
    }
}

/** 결제 한 줄 */
data class LedgerRow(
    val paidAt: ZonedDateTime,
    val time: String,
    val merchant: String,
    val initial: String,
    /** 무엇을 샀는지: "펜텔 에너겔 볼펜 0.7 ×2, 고시펜 외 1개" · 답 · "답 기다리는 중" · 결제수단 */
    val what: String,
    /** 큰 줄: 산 것(품목 · 답)이 있으면 그것, 없으면 가게 */
    val title: String,
    /** 작은 줄 (시각 뒤): title 이 산 것이면 가게, 아니면 what ("답 기다리는 중" · 결제수단) */
    val sub: String,
    /** 대표 분류 꼬리표 ("간식/카페"). 분류 전이면 null */
    val category: String?,
    /** 붙은 태그 이름 ("제주여행"). 분류 꼬리표 옆에 따로 보인다 */
    val tags: List<String>,
    val amount: String,
    /** 외화면 "≈7,342원" */
    val krw: String?,
    val paymentMethod: String,
    val canceled: Boolean,
    /** 통계 분류 (StatsData.key). 취소된 결제는 통계에 들지 않으므로 null */
    val statsKey: String?,
    /** 달력 칸 합계에 드는 원화 금액 (원 단위). 취소됐거나 환산 전이면 null. 통계에서 분류를 빼면 ledger.js 가 이것으로 칸 합계를 다시 낸다 */
    val krwValue: Long?,
) {
    companion object {
        private val TIME = DateTimeFormatter.ofPattern("HH:mm")

        fun of(t: TransactionView): LedgerRow {
            val merchant = t.merchant ?: "(가맹점 모름)"
            val waiting = t.questionStatus == LedgerQuestionStatus.WAITING || t.questionStatus == LedgerQuestionStatus.ASKED
            val what = when {
                t.items.isNotEmpty() -> items(t.items)
                waiting -> "답 기다리는 중"
                else -> t.answer
            }
            val bought = if (t.items.isNotEmpty()) items(t.items) else t.answer?.takeIf { !waiting && it.isNotBlank() }
            val shownWhat = what?.takeIf { it.isNotBlank() } ?: t.paymentMethod ?: ""
            return LedgerRow(
                paidAt = t.paidAt,
                time = t.paidAt.format(TIME),
                merchant = merchant,
                initial = merchant.trim().take(1).ifEmpty { "?" },
                what = shownWhat,
                title = bought ?: merchant,
                sub = if (bought != null) merchant else shownWhat,
                category = t.category?.let { it.minor ?: it.major },
                tags = t.tags,
                amount = if (t.currency == "KRW") "${t.amount.number()}원" else "${t.amount.number()} ${t.currency}",
                krw = t.amountKrw?.takeIf { t.currency != "KRW" }?.let { "≈${it.number()}원" },
                paymentMethod = t.paymentMethod ?: "",
                canceled = t.canceledAt != null,
                statsKey = if (t.canceledAt != null) null else StatsData.key(t.category?.major ?: LedgerSummaryService.UNCATEGORIZED, t.category?.minor),
                krwValue = t.amountKrw?.takeIf { t.canceledAt == null }?.setScale(0, RoundingMode.HALF_UP)?.toLong(),
            )
        }

        /** 같은 이름은 수량을 합쳐 하나로, 앞의 SHOWN_ITEMS 개만 이름을 쓰고 나머지는 "외 N개" */
        private fun items(items: List<ItemView>): String {
            val merged = items.groupBy { it.name }.map { (name, same) -> name to same.sumOf { it.quantity } }
            val shown = merged.take(SHOWN_ITEMS).joinToString(", ") { (name, quantity) -> if (quantity > 1) "$name ×$quantity" else name }
            val rest = merged.size - SHOWN_ITEMS
            return if (rest > 0) "$shown 외 ${rest}개" else shown
        }

        private const val SHOWN_ITEMS = 2
    }
}

/** 달마다 합계 한 줄 (최근 달부터). 막대는 가장 많이 쓴 달 대비 */
data class MonthRow(val label: String, val month: String, val amount: String, val widthStyle: String, val current: Boolean) {
    companion object {
        fun of(totals: List<MonthBreakdown>, selected: YearMonth): List<MonthRow> {
            val max = totals.maxOfOrNull { it.total.amount }?.takeIf { it.signum() > 0 } ?: BigDecimal.ONE
            return totals.asReversed().map {
                val ratio = (it.total.amount.max(BigDecimal.ZERO).toDouble() / max.toDouble() * 100).coerceIn(0.0, 100.0)
                MonthRow("${it.month.monthValue}월", it.month.toString(), "${it.total.amount.number()}원", "width: $ratio%", it.month == selected)
            }
        }
    }
}

/**
 * 통계에서 분류를 뺄 때 브라우저가 다시 계산할 재료 (ledger.js 가 data-stats 로 읽는다).
 * months 는 오래된 달부터, 마지막이 고른 달이고 그 앞이 지난달이다. 금액은 원 단위 정수
 */
data class StatsData(val days: Int, val months: List<StatsMonth>) {
    data class StatsMonth(val label: String, val count: Int, val unconverted: Int, val groups: List<StatsGroup>)

    /**
     * key: "대분류>소분류" (소분류가 없으면 "대분류>"). 결제 줄의 data-stats-key 와 같다.
     * tagged: amount 중 태그가 붙은 결제 몫 (고른 달만, 다른 달은 0). 분류 줄은 amount - tagged 를 보이고, 합계 · 달마다 막대는 amount 를 쓴다
     */
    data class StatsGroup(val key: String, val major: String, val minor: String?, val amount: Long, val count: Int, val tagged: Long = 0)

    companion object {
        fun key(major: String, minor: String?) = "$major>${minor ?: ""}"

        /** 분류(key)별로 태그가 붙은 결제의 합계 (취소 · 환산 전 외화 빼고, 원 단위) */
        fun tagged(transactions: List<TransactionView>): Map<String, Long> = counted(transactions).filter { it.tags.isNotEmpty() }
            .groupBy { key(it.category?.major ?: LedgerSummaryService.UNCATEGORIZED, it.category?.minor) }
            .mapValues { (_, list) -> list.fold(BigDecimal.ZERO) { a, t -> a + t.amountKrw!! }.setScale(0, RoundingMode.HALF_UP).toLong() }

        /** tagged 는 고른 달(breakdown 의 마지막)에만 붙인다 */
        fun of(breakdown: List<MonthBreakdown>, days: Int, tagged: Map<String, Long> = emptyMap()) = StatsData(
            days = days,
            months = breakdown.mapIndexed { i, m ->
                val last = i == breakdown.lastIndex
                StatsMonth(
                    label = "${m.month.monthValue}월",
                    count = m.total.count,
                    unconverted = m.total.unconverted,
                    groups = m.categories.map {
                        val key = key(it.major, it.minor)
                        val amount = it.amount.setScale(0, RoundingMode.HALF_UP).toLong()
                        StatsGroup(key, it.major, it.minor, amount, it.count, if (last) (tagged[key] ?: 0L).coerceAtMost(amount) else 0L)
                    },
                )
            },
        )
    }
}
