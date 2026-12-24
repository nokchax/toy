package com.nokchax.toy.api.mcp

import com.nokchax.toy.common.domain.habit.HabitCheckRepository
import com.nokchax.toy.common.domain.habit.HabitCheckStatus
import com.nokchax.toy.common.domain.habit.HabitPauseRepository
import com.nokchax.toy.common.domain.habit.HabitRepository
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.habit.HabitCleaner
import com.nokchax.toy.common.habit.HabitDayStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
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
    @Autowired private val checkRepository: HabitCheckRepository,
    @Autowired private val pauseRepository: HabitPauseRepository,
    @Autowired private val habitCleaner: HabitCleaner,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired private val clock: Clock,
) {
    @BeforeEach
    fun setUp() = habitCleaner.clear()

    @Test
    fun `등록하고 바꾸면 목록과 오늘 할 습관에 나온다`() {
        val habit = tools.add("약", "매일 08:00", null)
        assertThat(habit).extracting("schedule", "reminder", "daily").containsExactly("매일 08:00", "제시간 알림", true)

        assertThat(tools.update("약", null, "평일 08:00 주말 10:00", "10분전")).extracting("schedule", "reminder").containsExactly("평일 08:00 · 주말 10:00", "10분 전 알림")
        assertThat(tools.list().map { it.name }).containsExactly("약")
        assertThat(tools.today().due.single().habit.name).isEqualTo("약")
    }

    @Test
    fun `완료하고 코멘트를 고치고 되돌린다`() {
        val habit = tools.add("약", "매일 08:00", null)

        val done = tools.check("약", "done", null, "물이랑")
        assertThat(done).extracting("status", "comment").containsExactly(HabitCheckStatus.DONE, "물이랑")
        assertThat(tools.check(habit.id.toString(), "COMMENT", null, "저녁에도").comment).isEqualTo("저녁에도")
        assertThat(tools.history("약", null, null).streak).isEqualTo(1)
        assertThat(tools.check("약", "UNDO", null, null).status).isEqualTo(HabitCheckStatus.PENDING)
    }

    @Test
    fun `날짜가 틀린 기록 조회와 습관을 시작하기 전 날의 완료는 거절한다`() {
        tools.add("약", "매일 08:00", null)
        val yesterday = LocalDate.now(clock).minusDays(1).toString()

        assertThatThrownBy { tools.history("약", "어제", null) }.hasMessageContaining("yyyy-MM-dd")
        assertThatThrownBy { tools.check("약", "DONE", yesterday, null) }.hasMessageContaining("하는 날이 아니다옹")
    }

    @Test
    fun `쉬는 동안은 오늘 할 습관에서 빠지고, 다시 하면 돌아온다`() {
        tools.add("약", "매일 08:00", null)
        val today = LocalDate.now(clock)

        assertThat(tools.pause("약", today.minusDays(1).toString())).extracting("pausedOn", "paused").containsExactly(today.minusDays(1), true)
        assertThat(tools.list().single().paused).isTrue()
        assertThat(tools.today().due).isEmpty()
        assertThat(tools.history("약", today.toString(), null).days.map { it.status }).containsExactly(HabitDayStatus.PAUSED)
        assertThat(tools.resume("약").pausedOn).isNull()
        assertThat(tools.today().due.single().habit.name).isEqualTo("약")
    }

    @Test
    fun `지우면 습관과 완료 · 쉬기 기록이 모두 없어진다`() {
        tools.add("약", "매일 08:00", null)
        tools.check("약", "DONE", null, null)
        tools.pause("약", LocalDate.now(clock).minusDays(1).toString())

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
        assertThatThrownBy { tools.check("약", "잘함", null, null) }.isInstanceOf(BotException::class.java).hasMessage("action 은 DONE · SKIP · UNDO · COMMENT 중 하나다옹: 잘함")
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
    fun `기록의 시작 날짜 설명은 실제로 보는 범위와 같다`() {
        val from = HabitTools::class.java.methods.single { it.name == "history" }.parameters[1]

        assertThat(from.getAnnotation(McpToolParam::class.java).description).contains("3주 전 월요일")
    }

    @Test
    fun `알림 없음은 등록할 때도 바꿀 때도 알림을 끈다`() {
        assertThat(tools.add("약", "매일 08:00", "없음").reminder).isEqualTo("알림 없음")
        assertThat(tools.update("약", null, null, "제시간").reminder).isEqualTo("제시간 알림")
        assertThat(tools.update("약", null, null, "없음").reminder).isEqualTo("알림 없음")
    }

    @Test
    fun `쉼과 같이 준 코멘트를 저장하지 못하면 쉼도 남지 않는다`() {
        val habit = tools.add("약", "매일 08:00", null)

        rejectingComments {
            assertThatThrownBy { tools.check("약", "SKIP", null, "감기") }.isInstanceOf(DataIntegrityViolationException::class.java)
        }

        assertThat(checkRepository.findByHabitIdAndDueOn(habit.id, LocalDate.now(clock))).isNull()
    }

    private fun rejectingComments(block: () -> Unit) {
        jdbc.execute("ALTER TABLE habit_checks ADD CONSTRAINT reject_comment CHECK (comment IS NULL)")
        try {
            block()
        } finally {
            jdbc.execute("ALTER TABLE habit_checks DROP CONSTRAINT reject_comment")
        }
    }
}
