package com.nokchax.toy.bot.habit

import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.habit.HabitPauseRepository
import com.nokchax.toy.common.habit.HabitCheckService
import com.nokchax.toy.common.habit.HabitCleaner
import com.nokchax.toy.common.habit.HabitDayStatus
import com.nokchax.toy.common.habit.HabitQueryService
import com.nokchax.toy.common.habit.HabitReminderService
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
class HabitPauseFlowTest(
    @Autowired private val habitService: HabitService,
    @Autowired private val reminderService: HabitReminderService,
    @Autowired private val habitQueryService: HabitQueryService,
    @Autowired private val checkService: HabitCheckService,
    @Autowired private val pauseRepository: HabitPauseRepository,
    @Autowired private val habitCleaner: HabitCleaner,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    private val chatId = 100L

    @BeforeEach
    fun setUp() = habitCleaner.clear()

    @Test
    fun `쉬는 동안은 알림 · 오늘 습관 · 못한 날 · 달성률에서 빠지고, 연속은 이어지며, 여러 번 쉬고 다시 할 수 있다`() {
        habitService.add(chatId, "영어", HabitScheduleText.parse("평일 20:00"), 0, mon)
        checkService.done(chatId, "영어", mon, null, at(mon, "20:10"))

        val paused = habitService.pause(chatId, "영어", tue, tue)
        assertThat(paused).extracting("pausedOn", "paused").containsExactly(tue, true)
        assertThat(HabitFormats.list(habitService.list(chatId))).contains("영어 · 평일 20:00 · 제시간 알림 · ⏸️ 12/1(화) 부터 쉬는 중")
        assertThat(habitQueryService.today(chatId, wed).due).isEmpty()
        assertThat(reminderService.dueReminders(at(wed, "20:00"))).isEmpty()
        assertThatThrownBy { habitService.pause(chatId, "영어", wed, wed) }.hasMessageContaining("12/1(화) 부터 쉬는 중이다옹")
        assertThatThrownBy { checkService.done(chatId, "영어", wed, null, at(wed, "20:00")) }.hasMessageContaining("쉬는 기간이다옹")
        assertThatThrownBy { checkService.skip(chatId, "영어", wed, null, at(wed, "20:00")) }.hasMessageContaining("쉬는 기간이다옹")

        assertThat(habitService.resume(chatId, "영어", fri).paused).isFalse()
        assertThatThrownBy { habitService.resume(chatId, "영어", fri) }.hasMessageContaining("쉬는 중이 아니다옹")
        assertThatThrownBy { habitService.pause(chatId, "영어", wed, fri) }.hasMessageContaining("12/4(금) 에 다시 시작했다옹")
        assertThat(habitQueryService.today(chatId, fri).due.map { it.habit.name }).containsExactly("영어")
        assertThat(reminderService.dueReminders(at(fri, "20:00")).map { it.name }).containsExactly("영어")
        checkService.done(chatId, "영어", fri, null, at(fri, "20:10"))

        val history = habitQueryService.history(chatId, "영어", mon, mon.plusDays(6), fri)
        assertThat(history.days.map { it.status }).containsExactly(
            HabitDayStatus.DONE,
            HabitDayStatus.PAUSED,
            HabitDayStatus.PAUSED,
            HabitDayStatus.PAUSED,
            HabitDayStatus.DONE,
            HabitDayStatus.OFF,
            HabitDayStatus.OFF,
        )
        assertThat(history).extracting("done", "counted", "rate", "streak").containsExactly(2, 2, 100, 2)

        val nextMon = mon.plusWeeks(1)
        habitService.pause(chatId, "영어", nextMon, nextMon)
        assertThat(habitService.resume(chatId, "영어", nextMon.plusDays(2)).paused).isFalse()
        assertThat(pauseRepository.findAll().map { it.pausedOn to it.resumedOn }).containsExactly(tue to fri, nextMon to nextMon.plusDays(2))
        assertThat(habitQueryService.history(chatId, "영어", nextMon, nextMon.plusDays(2), nextMon.plusDays(2)).days.map { it.status })
            .containsExactly(HabitDayStatus.PAUSED, HabitDayStatus.PAUSED, HabitDayStatus.PENDING)
    }

    @Test
    fun `지난 날부터 쉬면 못한 날만 쉬는 기간이 되고 남긴 기록은 그대로, 오늘 쉬고 바로 다시 하면 쉰 기록이 남지 않는다`() {
        habitService.add(chatId, "약", HabitScheduleText.parse("08:00"), 0, mon)
        checkService.done(chatId, "약", mon, null, at(mon, "08:00"))
        checkService.done(chatId, "약", wed, "늦게", at(wed, "23:00"))

        assertThatThrownBy { habitService.pause(chatId, "약", fri, wed.plusDays(1)) }.hasMessageContaining("오늘이나 지난 날만")
        habitService.pause(chatId, "약", tue, wed.plusDays(1))

        val history = habitQueryService.history(chatId, "약", mon, wed.plusDays(1), wed.plusDays(1))
        assertThat(history.days.map { it.status }).containsExactly(HabitDayStatus.DONE, HabitDayStatus.PAUSED, HabitDayStatus.DONE, HabitDayStatus.PAUSED)
        assertThat(history.days[2].comment).isEqualTo("늦게")
        assertThat(history).extracting("rate", "streak").containsExactly(100, 2)

        val other = habitService.add(chatId, "운동", HabitScheduleText.parse("08:00"), 0, mon)
        habitService.pause(chatId, "운동", wed, wed)
        assertThat(habitService.resume(chatId, "운동", wed).paused).isFalse()
        assertThat(pauseRepository.findAll().map { it.habitId }).doesNotContain(other.id)
        assertThat(habitQueryService.today(chatId, wed).due.map { it.habit.name }).containsExactly("운동")
    }
}
