package com.nokchax.toy.external.web

import com.nokchax.toy.common.ledger.query.TransactionView
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

/**
 * 가계부 달력: 한 달 (일요일부터 6줄 이하), 칸마다 그 날 쓴 돈.
 * 합계는 화면 위 합계와 같이 취소 · 환산 전 외화를 뺀 원화 금액이다. 칸을 누르면 그 날 결제만 본다 (ledger.js)
 */
data class LedgerCalendar(val weekdays: List<String>, val weeks: List<List<LedgerDayCell>>) {
    companion object {
        fun of(month: YearMonth, transactions: List<TransactionView>, today: LocalDate): LedgerCalendar {
            val (first, last) = CalendarMonth.gridRange(month)
            val byDay = transactions.groupBy { it.paidAt.toLocalDate() }
            val cells = generateSequence(first) { it.plusDays(1) }.takeWhile { !it.isAfter(last) }.map { day ->
                val inMonth = YearMonth.from(day) == month
                val list = if (inMonth) byDay[day].orEmpty() else emptyList()
                val spent = list.filter { it.canceledAt == null }.mapNotNull { it.amountKrw }.fold(BigDecimal.ZERO, BigDecimal::add)
                LedgerDayCell(
                    day = day.dayOfMonth,
                    date = day.toString(),
                    inMonth = inMonth,
                    today = day == today,
                    weekday = when (day.dayOfWeek) {
                        DayOfWeek.SUNDAY -> "sun"
                        DayOfWeek.SATURDAY -> "sat"
                        else -> ""
                    },
                    count = list.size,
                    amount = spent.setScale(0, RoundingMode.HALF_UP).toLong().takeIf { it > 0 }?.let { cellAmount(it) },
                )
            }.toList()
            return LedgerCalendar(listOf("일", "월", "화", "수", "목", "금", "토"), cells.chunked(7))
        }

        private const val MAN = 10_000L

        /** 칸에 쓸 금액: "21,000", 좁은 칸에 안 들어가는 100만 원부터는 "123만" (ledger.js 의 cellAmount 와 같다) */
        fun cellAmount(won: Long): String = if (won >= 100 * MAN) "${DecimalFormat("#,##0").format(won / MAN)}만" else DecimalFormat("#,##0").format(won)
    }
}

/** 달력 칸 하나. weekday 는 "sun" · "sat" · "" (글자색), amount 는 "21,000" · "123만" (쓴 돈이 없으면 null) */
data class LedgerDayCell(
    val day: Int,
    /** "2026-11-29". 결제 목록의 날짜 묶음 (data-date) 과 같다 */
    val date: String,
    val inMonth: Boolean,
    val today: Boolean,
    val weekday: String,
    /** 그 날 결제 수 (취소 포함) */
    val count: Int,
    val amount: String?,
) {
    val anchor: String get() = "d-$date"

    /** 누르면 그 날 결제를 보는 칸 */
    val linked: Boolean get() = inMonth && count > 0
}
