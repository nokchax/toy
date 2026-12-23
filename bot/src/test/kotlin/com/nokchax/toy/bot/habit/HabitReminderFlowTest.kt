package com.nokchax.toy.bot.habit

import com.nokchax.toy.bot.ledger.LedgerAnswerHandler
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.habit.HabitCheckRepository
import com.nokchax.toy.common.domain.habit.HabitCheckStatus
import com.nokchax.toy.common.habit.HabitCheckService
import com.nokchax.toy.common.habit.HabitCleaner
import com.nokchax.toy.common.habit.HabitReminderService
import com.nokchax.toy.common.habit.HabitScheduleText
import com.nokchax.toy.common.habit.HabitService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.time.LocalTime

@SpringBootTest
@ActiveProfiles("test")
class HabitReminderFlowTest(
    @Autowired private val habitService: HabitService,
    @Autowired private val reminderService: HabitReminderService,
    @Autowired private val checkService: HabitCheckService,
    @Autowired private val answerHandler: LedgerAnswerHandler,
    @Autowired private val checkRepository: HabitCheckRepository,
    @Autowired private val habitCleaner: HabitCleaner,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    private val chatId = 100L

    @BeforeEach
    fun setUp() = habitCleaner.clear()

    @Test
    fun `알림은 그 시각에 한 번, 미리 완료하면 보내지 않고, 답장은 코멘트 · 완료가 된다`() {
        habitService.add(chatId, "운동", HabitScheduleText.parse("월수금 19:00"), 10, mon)
        habitService.add(chatId, "약", HabitScheduleText.parse("08:00"), 0, mon)
        checkService.done(chatId, "약", wed, null, at(wed, "07:30"))

        assertThat(reminderService.dueReminders(at(wed, "18:49"))).isEmpty()
        val due = reminderService.dueReminders(at(wed, "18:50")).single()
        assertThat(due.name).isEqualTo("운동")
        reminderService.reminded(due.habitId, due.dueOn, 901, at(wed, "18:50"))
        assertThat(reminderService.dueReminders(at(wed, "18:51"))).isEmpty()
        assertThat(reminderService.dueReminders(at(fri, "21:00"))).isEmpty()

        val reply = answerHandler.handle(chatId, 901, "스쿼트 50개")
        assertThat(reply.reply).contains("✅ 운동", "💬 스쿼트 50개")
        assertThat(checkRepository.findAll().single { it.reminderMessageId == 901 }.status).isEqualTo(HabitCheckStatus.DONE)
    }

    @Test
    fun `저녁 정리는 시각이 지난 안 한 습관과 이번 주에 채울 날을 하루 한 번`() {
        habitService.add(chatId, "운동", HabitScheduleText.parse("월수금 07:00"), 0, mon)
        habitService.add(chatId, "독서", HabitScheduleText.parse("금 21:00"), 0, mon)
        val now = at(fri, "19:00")

        assertThat(reminderService.recapChats(at(fri, "18:59"), LocalTime.of(19, 0))).isEmpty()
        assertThat(reminderService.recapChats(now, LocalTime.of(19, 0))).containsExactly(chatId)
        val recap = reminderService.recap(chatId, now)
        assertThat(recap.due.map { it.habit.name }).containsExactly("운동")
        assertThat(recap.fillable.map { it.dueOn }).containsExactly(mon, wed)
        assertThat(HabitFormats.recap(recap)).contains("🌙 오늘 아직 안 한 습관", "07:00 운동", "📅 이번 주에 놓친 습관", "운동 (11/30(월))")
        assertThat(HabitFormats.todayButtons(recap).flatten().map { it.callback }).containsExactly("/hb done ${recap.due.single().habit.id}")

        reminderService.recapped(chatId, fri)
        assertThat(reminderService.recapChats(at(fri, "20:00"), LocalTime.of(19, 0))).isEmpty()
    }
}
