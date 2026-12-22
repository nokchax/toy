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
import java.time.LocalDate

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
}
