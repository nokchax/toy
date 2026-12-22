package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.domain.habit.HabitCheckRepository
import com.nokchax.toy.common.domain.habit.HabitCheckStatus
import com.nokchax.toy.common.domain.habit.HabitPauseRepository
import com.nokchax.toy.common.domain.habit.HabitRepository
import com.nokchax.toy.common.domain.habit.HabitScheduleRepository
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.habit.HabitDayStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

@SpringBootTest
@ActiveProfiles("test")
class HabitToolsTest(
    @Autowired private val tools: HabitTools,
    @Autowired private val habitRepository: HabitRepository,
    @Autowired private val scheduleRepository: HabitScheduleRepository,
    @Autowired private val checkRepository: HabitCheckRepository,
    @Autowired private val pauseRepository: HabitPauseRepository,
    @Autowired private val clock: Clock,
) {
    @BeforeEach
    fun setUp() {
        checkRepository.deleteAll()
        pauseRepository.deleteAll()
        scheduleRepository.deleteAll()
        habitRepository.deleteAll()
    }

    @Test
    fun `등록 · 바꾸기 · 오늘 · 완료와 코멘트 · 되돌리기 · 기록 · 쉬기와 다시 하기 · 지우기`() {
        val habit = tools.add("약", "매일 08:00", null)
        assertThat(habit).extracting("schedule", "reminder", "daily").containsExactly("매일 08:00", "제시간 알림", true)
        assertThat(tools.update("약", null, "평일 08:00 주말 10:00", "10분전")).extracting("schedule", "reminder").containsExactly("평일 08:00 · 주말 10:00", "10분 전 알림")
        assertThat(tools.list().map { it.name }).containsExactly("약")
        assertThat(tools.today().due.single().habit.name).isEqualTo("약")

        val done = tools.check("약", "done", null, "물이랑")
        assertThat(done).extracting("status", "comment").containsExactly(HabitCheckStatus.DONE, "물이랑")
        assertThat(tools.check(habit.id.toString(), "COMMENT", null, "저녁에도").comment).isEqualTo("저녁에도")
        assertThat(tools.history("약", null, null).streak).isEqualTo(1)
        assertThat(tools.check("약", "UNDO", null, null).status).isEqualTo(HabitCheckStatus.PENDING)
        assertThatThrownBy { tools.check("약", "잘함", null, null) }.isInstanceOf(BotException::class.java).hasMessageContaining("DONE · SKIP")
        assertThatThrownBy { tools.history("약", "어제", null) }.hasMessageContaining("yyyy-MM-dd")

        val yesterday = LocalDate.now(clock).minusDays(1).toString()
        assertThatThrownBy { tools.check("약", "DONE", yesterday, null) }.hasMessageContaining("하는 날이 아니다옹")

        val today = LocalDate.now(clock)
        assertThat(tools.pause("약", today.minusDays(1).toString())).extracting("pausedOn", "paused").containsExactly(today.minusDays(1), true)
        assertThat(tools.list().single().paused).isTrue()
        assertThat(tools.today().due).isEmpty()
        assertThat(tools.history("약", today.toString(), null).days.map { it.status }).containsExactly(HabitDayStatus.PAUSED)
        assertThat(tools.resume("약").pausedOn).isNull()
        assertThat(tools.today().due.single().habit.name).isEqualTo("약")

        assertThat(tools.delete("약").name).isEqualTo("약")
        assertThat(habitRepository.findAll()).isEmpty()
        assertThat(checkRepository.findAll()).isEmpty()
        assertThat(pauseRepository.findAll()).isEmpty()
    }

    @Test
    fun `쉼은 SKIP · SKIPPED 로 남기고 코멘트를 같이 줄 수 있다`() {
        tools.add("약", "매일 08:00", null)

        assertThat(tools.check("약", "skip", null, null)).extracting("status", "comment").containsExactly(HabitCheckStatus.SKIPPED, null)
        assertThat(tools.check("약", "SKIPPED", null, "감기")).extracting("status", "comment").containsExactly(HabitCheckStatus.SKIPPED, "감기")
    }

    @Test
    fun `코멘트가 빈 COMMENT 와 모르는 action 은 거절하고, 날짜가 틀리면 날짜부터 거절한다`() {
        tools.add("약", "매일 08:00", null)

        assertThatThrownBy { tools.check("약", "COMMENT", null, null) }.isInstanceOf(BotException::class.java).hasMessage("코멘트가 비었다옹")
        assertThatThrownBy { tools.check("약", "잘함", null, null) }.hasMessage("action 은 DONE · SKIP · UNDO · COMMENT 중 하나다옹: 잘함")
        assertThatThrownBy { tools.check("약", "잘함", "어제", null) }.hasMessageContaining("yyyy-MM-dd")
    }

    @Test
    fun `기록은 기간이 없으면 3주 전 월요일부터 오늘까지 본다`() {
        tools.add("약", "매일 08:00", null)
        val today = LocalDate.now(clock)

        val days = tools.history("약", null, null).days.map { it.date }

        assertThat(days.first()).isEqualTo(today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(3))
        assertThat(days.last()).isEqualTo(today)
    }

    @Test
    fun `등록할 때 알림 없음을 주면 지금은 제시간 알림이 된다`() {
        assertThat(tools.add("약", "매일 08:00", "없음").reminder).isEqualTo("제시간 알림")
        assertThat(tools.update("약", null, null, "없음").reminder).isEqualTo("알림 없음")
    }
}
