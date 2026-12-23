package com.nokchax.toy.bot.habit

import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.habit.HabitCleaner
import com.nokchax.toy.common.habit.HabitScheduleText
import com.nokchax.toy.common.habit.HabitService
import com.nokchax.toy.common.habit.ReminderSetting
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
class HabitManageFlowTest(
    @Autowired private val habitService: HabitService,
    @Autowired private val habitCleaner: HabitCleaner,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    private val chatId = 100L

    @BeforeEach
    fun setUp() = habitCleaner.clear()

    @Test
    fun `이름 · 번호 · 이름 일부로 습관을 찾고, 못 찾거나 여럿이면 거절한다`() {
        val morning = habitService.add(chatId, " 아침   운동 ", HabitScheduleText.parse("07:00"), 0, mon)
        habitService.add(chatId, "저녁 운동", HabitScheduleText.parse("19:00"), 0, mon)

        assertThat(morning.name).isEqualTo("아침 운동")
        assertThat(listOf("${morning.id}", "#${morning.id}", "아침  운동", "아침").map { habitService.get(chatId, it).id }).containsOnly(morning.id)
        assertThatThrownBy { habitService.get(chatId, "운동") }.hasMessage("[운동] 이 든 습관이 여럿이다옹: 아침 운동, 저녁 운동")
        assertThatThrownBy { habitService.get(chatId, "독서") }.hasMessage("없는 습관이다옹: 독서")
        assertThatThrownBy { habitService.get(999L, "${morning.id}") }.hasMessage("없는 습관이다옹: ${morning.id}")
    }

    @Test
    fun `쓸 수 없는 이름 · 알림 · 겹치는 일정은 거절하고, 바꾸면 넘긴 것만 바뀐다`() {
        val daily = HabitScheduleText.parse("08:00")
        habitService.add(chatId, "약", daily, 0, mon)
        habitService.add(chatId, "물", daily, 0, mon)

        assertThatThrownBy { habitService.add(chatId, " ", daily, 0, mon) }.hasMessage("습관 이름이 비었다옹")
        assertThatThrownBy { habitService.add(chatId, "가".repeat(33), daily, 0, mon) }.hasMessage("습관 이름은 32자까지다옹")
        assertThatThrownBy { habitService.add(chatId, "12", daily, 0, mon) }.hasMessageContaining("숫자만으로 된 이름은 쓸 수 없다옹")
        assertThatThrownBy { habitService.add(chatId, "약", daily, 0, mon) }.hasMessage("이미 있는 습관이다옹: 약")
        assertThatThrownBy { habitService.add(chatId, "독서", daily, -1, mon) }.hasMessage("알림은 0분 ~ 하루 전까지만 된다옹")
        assertThatThrownBy { habitService.add(chatId, "독서", daily + daily, 0, mon) }.hasMessageContaining("같은 요일이 두 번 들어갔다옹")
        assertThatThrownBy { habitService.update(chatId, "약", "물", null, null) }.hasMessage("이미 있는 습관이다옹: 물")

        assertThat(habitService.update(chatId, "약", "비타민", null, null)).extracting("name", "schedule", "reminder").containsExactly("비타민", "매일 08:00", "제시간 알림")
        assertThat(habitService.update(chatId, "비타민", "비타민", HabitScheduleText.parse("주말 10:00"), ReminderSetting(null))).extracting("name", "schedule", "reminder").containsExactly("비타민", "주말 10:00", "알림 없음")
    }
}
