package com.nokchax.toy.bot.habit

import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.habit.HabitCheckRepository
import com.nokchax.toy.common.domain.habit.HabitCheckStatus
import com.nokchax.toy.common.domain.habit.HabitScheduleRepository
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.habit.HabitCheckService
import com.nokchax.toy.common.habit.HabitCleaner
import com.nokchax.toy.common.habit.HabitDayStatus
import com.nokchax.toy.common.habit.HabitQueryService
import com.nokchax.toy.common.habit.HabitScheduleText
import com.nokchax.toy.common.habit.HabitService
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean

@SpringBootTest
@ActiveProfiles("test")
class HabitCheckFlowTest(
    @Autowired private val habitService: HabitService,
    @Autowired private val habitQueryService: HabitQueryService,
    @Autowired private val checkService: HabitCheckService,
    @Autowired private val scheduleRepository: HabitScheduleRepository,
    @Autowired private val checkRepository: HabitCheckRepository,
    @Autowired private val habitCleaner: HabitCleaner,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    private val chatId = 100L

    @BeforeEach
    fun setUp() = habitCleaner.clear()

    @Test
    fun `매일이 아닌 습관은 놓친 날을 그 주 남은 날에 채우고, 할 시각 전에도 완료할 수 있다`() {
        habitService.add(chatId, "독서", HabitScheduleText.parse("월수금 21:00"), 0, mon)

        val filled = checkService.done(chatId, "독서", tue, "30쪽", at(tue, "22:00"))
        assertThat(filled.dueOn).isEqualTo(mon)
        assertThat(filled.madeUp).isTrue()
        assertThat(HabitFormats.checked(filled)).contains("11/30(월) 몫을 12/1(화) 에 채웠다옹", "💬 30쪽")
        assertThatThrownBy { checkService.done(chatId, "독서", tue, null, at(tue, "22:10")) }.isInstanceOf(BotException::class.java).hasMessageContaining("이번 주에 채울 날도 없다옹")

        assertThat(checkService.done(chatId, "독", wed, null, at(wed, "07:00")).dueOn).isEqualTo(wed)

        val history = habitQueryService.history(chatId, "독서", mon, mon.plusDays(6), wed)
        assertThat(history.days.map { it.status }).containsExactly(
            HabitDayStatus.MADE_UP,
            HabitDayStatus.OFF,
            HabitDayStatus.DONE,
            HabitDayStatus.OFF,
            HabitDayStatus.UPCOMING,
            HabitDayStatus.OFF,
            HabitDayStatus.OFF,
        )
        assertThat(history).extracting("done", "counted", "rate", "streak").containsExactly(2, 2, 100, 2)

        assertThat(habitQueryService.today(chatId, fri.plusDays(3)).fillable).isEmpty()
    }

    @Test
    fun `매일 하는 습관은 채우지 않고, 쉼 · 되돌리기 · 코멘트를 남긴다`() {
        habitService.add(chatId, "약", HabitScheduleText.parse("08:00"), 0, mon)

        checkService.done(chatId, "약", tue, null, at(tue, "08:05"))
        assertThatThrownBy { checkService.done(chatId, "약", tue, null, at(tue, "09:00")) }.hasMessageContaining("이미 남겼다옹")
        assertThat(checkService.undo(chatId, "약", tue).status).isEqualTo(HabitCheckStatus.PENDING)
        assertThat(checkService.skip(chatId, "약", tue, null, at(tue, "09:00")).status).isEqualTo(HabitCheckStatus.SKIPPED)
        assertThat(checkService.comment(chatId, "약", tue, "감기").comment).isEqualTo("감기")

        val history = habitQueryService.history(chatId, "약", mon, wed, wed)
        assertThat(history.days.map { it.status }).containsExactly(HabitDayStatus.MISSED, HabitDayStatus.SKIPPED, HabitDayStatus.PENDING)
        assertThat(history.rate).isZero()
        assertThat(habitQueryService.today(chatId, wed).fillable).isEmpty()
    }

    @Test
    fun `기록이 없거나 이미 한 날은 되돌리기 · 코멘트 · 쉼을 거절하고, 버튼은 다시 눌러도 그대로다`() {
        val habit = habitService.add(chatId, "독서", HabitScheduleText.parse("월수금 21:00"), 0, mon)
        val now = at(mon, "21:00")

        assertThatThrownBy { checkService.undo(chatId, "독서", mon) }.hasMessage("11/30(월) 에 남긴 독서 기록이 없다옹")
        assertThatThrownBy { checkService.comment(chatId, "독서", mon, "글") }.hasMessageContaining("먼저 완료해줘라옹")
        assertThatThrownBy { checkService.skip(chatId, "독서", tue, null, now) }.hasMessage("12/1(화) 은 독서 하는 날이 아니다옹")
        val checkId = checkService.done(chatId, "독서", mon, null, now).checkId
        assertThatThrownBy { checkService.skip(chatId, "독서", mon, null, now) }.hasMessage("11/30(월) 독서 은 이미 했다옹 (되돌리려면 undo)")

        val again = checkService.doneByCheck(chatId, checkId, now.plusHours(1))
        assertThat(again.doneAt!!.toInstant()).isEqualTo(now.toInstant())
        assertThat(checkService.skipByCheck(chatId, checkId, now).status).isEqualTo(HabitCheckStatus.DONE)
        assertThatThrownBy { checkService.doneByCheck(999L, checkId, now) }.hasMessage("없는 습관 기록이다옹: #$checkId")
        assertThat(checkService.replyToReminder(chatId, 12345, "글", now)).isNull()

        habitService.delete(chatId, "${habit.id}")
        assertThat(checkRepository.count() + scheduleRepository.count()).isZero()
    }

    @Test
    fun `기록은 기간이 거꾸로거나 400일을 넘으면 거절하고, 최장 연속은 보여 주는 기간 전부터 센다`() {
        habitService.add(chatId, "약", HabitScheduleText.parse("08:00"), 0, mon)
        listOf(0L, 1L, 3L).forEach { checkService.done(chatId, "약", mon.plusDays(it), null, at(mon.plusDays(it), "08:00")) }

        assertThatThrownBy { habitQueryService.history(chatId, "약", tue, mon, tue) }.hasMessage("끝 날짜(2026-11-30)가 시작 날짜(2026-12-01)보다 앞이다옹")
        assertThatThrownBy { habitQueryService.history(chatId, "약", mon.minusDays(401), mon, mon) }.hasMessage("기록은 한 번에 400일까지 볼 수 있다옹")
        assertThat(habitQueryService.history(chatId, "약", wed, fri, fri)).extracting("done", "counted", "rate", "streak", "bestStreak").containsExactly(1, 2, 50, 1, 2)
        assertThat(habitQueryService.histories(chatId, mon, tue, fri).single().rate).isEqualTo(100)
    }
}
