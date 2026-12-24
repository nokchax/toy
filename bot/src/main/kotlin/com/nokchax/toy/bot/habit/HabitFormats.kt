package com.nokchax.toy.bot.habit

import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.common.domain.habit.HabitCheckStatus
import com.nokchax.toy.common.habit.CheckResult
import com.nokchax.toy.common.habit.HabitDayStatus
import com.nokchax.toy.common.habit.HabitHistory
import com.nokchax.toy.common.habit.HabitScheduleText
import com.nokchax.toy.common.habit.HabitView
import com.nokchax.toy.common.habit.Reminder
import com.nokchax.toy.common.habit.TodayHabits
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

object HabitFormats {
    private val TIME = DateTimeFormatter.ofPattern("HH:mm")

    fun date(date: LocalDate) = HabitScheduleText.date(date)

    fun one(h: HabitView) = "💪 ${h.name} · ${h.schedule} · ${h.reminder}${pause(h)}"

    fun list(habits: List<HabitView>): String = if (habits.isEmpty()) {
        "💪 습관이 없다옹. /hb add 운동 월수금 19:00 처럼 등록해줘라옹"
    } else {
        "💪 습관 ${habits.size}개\n" + habits.joinToString("\n") { "#${it.id} ${it.name} · ${it.schedule} · ${it.reminder}${pause(it)}" }
    }

    fun today(t: TodayHabits): String = buildString {
        append("💪 오늘(${date(t.date)}) 습관")
        if (t.due.isEmpty()) append("\n오늘 할 습관은 없다옹")
        t.due.forEach { append("\n${mark(it.status)} ${it.time.format(TIME)} ${it.habit.name}${it.comment?.let { c -> " — $c" } ?: ""}") }
        if (t.fillable.isNotEmpty()) {
            append("\n\n📅 이번 주에 채울 수 있다옹")
            t.fillable.forEach { append("\n· ${it.name} (${date(it.dueOn)} 놓침)") }
        }
    }

    fun todayButtons(t: TodayHabits): List<List<Button>> {
        val pending = t.due.filter { it.status == HabitDayStatus.PENDING }.map { it.habit.id to it.habit.name }
        val fill = t.fillable.map { it.habitId to it.name }
        return (pending + fill).distinctBy { it.first }.map { (id, name) -> Button("✅ $name", "/hb done $id") }.chunked(2)
    }

    fun recap(t: TodayHabits): String = buildString {
        if (t.due.isNotEmpty()) {
            append("🌙 오늘 아직 안 한 습관이다옹")
            t.due.forEach { append("\n· ${it.time.format(TIME)} ${it.habit.name}") }
        }
        if (t.fillable.isNotEmpty()) {
            if (isNotEmpty()) append("\n\n")
            append("📅 이번 주에 놓친 습관, 오늘 하면 채울 수 있다옹")
            t.fillable.forEach { append("\n· ${it.name} (${date(it.dueOn)})") }
        }
    }

    fun reminder(r: Reminder, today: LocalDate) = "⏰ ${r.name} 할 시간이다옹 (${if (r.dueOn == today) "" else "${date(r.dueOn)} "}${r.time.format(TIME)})\n답장으로 한마디 남기면 완료로 기록한다옹"

    fun reminderButtons(checkId: Long) = listOf(listOf(Button("✅ 완료", "/hb ok $checkId"), Button("⏭ 오늘은 쉼", "/hb rest $checkId")))

    fun checked(r: CheckResult): String {
        val head = when (r.status) {
            HabitCheckStatus.DONE -> done(r)
            HabitCheckStatus.SKIPPED -> "⏭ ${r.habit.name} — ${date(r.dueOn)} 은 쉬는 걸로 했다옹"
            HabitCheckStatus.PENDING -> "↩️ ${r.habit.name} — ${date(r.dueOn)} 기록을 되돌렸다옹"
        }
        return head + (r.comment?.let { "\n💬 $it" } ?: "")
    }

    fun history(h: HabitHistory): String = buildString {
        append("💪 ${h.habit.name} · ${h.habit.schedule}${pause(h.habit)}\n")
        append(h.rate?.let { "최근 ${h.days.size / DAYS_PER_WEEK}주 ${h.done}/${h.counted} ($it%)" } ?: "아직 셀 날이 없다옹")
        append(" · 연속 ${h.streak} · 최장 ${h.bestStreak}\n")
        append("월화수목금토일\n")
        h.days.chunked(DAYS_PER_WEEK).forEach { week -> append(week.joinToString("") { cell(it.status) }).append("\n") }
        append("✅ 함 🟩 채움 ⏭ 쉼 ⏸️ 쉬는 기간 ❌ 못함 ⏳ 오늘")
        h.days.filter { it.comment != null }.takeLast(MAX_HISTORY_COMMENTS).forEach { append("\n💬 ${date(it.date)} ${it.comment}") }
    }

    fun deleteConfirm(h: HabitView) = "🗑 ${h.name} 습관과 기록을 모두 지울까옹?\n${one(h)}"

    fun deleteButtons(id: Long) = listOf(listOf(Button("🗑 지우기", "/hb delok $id"), Button("그만", "/hb list")))

    fun paused(h: HabitView) = "⏸️ ${h.name} 은 ${date(h.pausedOn!!)} 부터 쉰다옹. 쉬는 동안은 알림이 없고 못한 날로 치지 않는다옹 (다시 하려면 /hb resume ${h.name})"

    fun resumed(h: HabitView) = "▶️ ${h.name} 다시 시작이다옹\n${one(h)}"

    fun time(time: LocalTime): String = time.format(TIME)

    private fun pause(h: HabitView) = h.pausedOn?.let { " · ⏸️ ${date(it)} 부터 쉬는 중" } ?: ""

    private fun done(r: CheckResult): String {
        if (r.madeUp) return "✅ ${r.habit.name} — ${date(r.dueOn)} 몫을 ${date(r.doneOn!!)} 에 채웠다옹"
        return "✅ ${r.habit.name} 완료다옹 (${date(r.dueOn)}${r.doneAt?.let { " ${it.format(TIME)}" } ?: ""})"
    }

    private fun mark(status: HabitDayStatus) = when (status) {
        HabitDayStatus.DONE, HabitDayStatus.MADE_UP -> "✅"
        HabitDayStatus.SKIPPED -> "⏭"
        HabitDayStatus.MISSED -> "❌"
        else -> "⏳"
    }

    private fun cell(status: HabitDayStatus) = when (status) {
        HabitDayStatus.DONE -> "✅"
        HabitDayStatus.MADE_UP -> "🟩"
        HabitDayStatus.SKIPPED -> "⏭"
        HabitDayStatus.PAUSED -> "⏸️"
        HabitDayStatus.MISSED -> "❌"
        HabitDayStatus.PENDING -> "⏳"
        HabitDayStatus.UPCOMING, HabitDayStatus.OFF -> "▫️"
    }

    private const val DAYS_PER_WEEK = 7
    private const val MAX_HISTORY_COMMENTS = 3
}
