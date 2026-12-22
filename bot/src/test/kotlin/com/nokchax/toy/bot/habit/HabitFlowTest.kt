package com.nokchax.toy.bot.habit

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.bot.ledger.LedgerAnswerHandler
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.habit.HabitCheckRepository
import com.nokchax.toy.common.domain.habit.HabitCheckStatus
import com.nokchax.toy.common.domain.habit.HabitPauseRepository
import com.nokchax.toy.common.domain.habit.HabitRecapRepository
import com.nokchax.toy.common.domain.habit.HabitRepository
import com.nokchax.toy.common.domain.habit.HabitScheduleRepository
import com.nokchax.toy.common.exception.BotException
import com.nokchax.toy.common.habit.HabitCheckService
import com.nokchax.toy.common.habit.HabitDayStatus
import com.nokchax.toy.common.habit.HabitQueryService
import com.nokchax.toy.common.habit.HabitReminderService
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
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

@SpringBootTest
@ActiveProfiles("test")
class HabitFlowTest(
    @Autowired private val habitService: HabitService,
    @Autowired private val reminderService: HabitReminderService,
    @Autowired private val habitQueryService: HabitQueryService,
    @Autowired private val checkService: HabitCheckService,
    @Autowired private val dispatcher: CommandDispatcher,
    @Autowired private val answerHandler: LedgerAnswerHandler,
    @Autowired private val habitRepository: HabitRepository,
    @Autowired private val scheduleRepository: HabitScheduleRepository,
    @Autowired private val checkRepository: HabitCheckRepository,
    @Autowired private val recapRepository: HabitRecapRepository,
    @Autowired private val pauseRepository: HabitPauseRepository,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    private val chatId = 100L
    private val seoul = ZoneId.of("Asia/Seoul")

    private val mon = LocalDate.of(2026, 11, 30)
    private val tue = mon.plusDays(1)
    private val wed = mon.plusDays(2)
    private val fri = mon.plusDays(4)

    private fun at(date: LocalDate, time: String) = date.atTime(LocalTime.parse(time)).atZone(seoul)

    private fun send(text: String) = dispatcher.dispatch(BotRequest.parse(text, chatId)!!) as TextResponse

    @BeforeEach
    fun setUp() {
        checkRepository.deleteAll()
        scheduleRepository.deleteAll()
        habitRepository.deleteAll()
        recapRepository.deleteAll()
        pauseRepository.deleteAll()
    }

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
        assertThat(checkService.skip(chatId, "약", tue, at(tue, "09:00")).status).isEqualTo(HabitCheckStatus.SKIPPED)
        assertThat(checkService.comment(chatId, "약", tue, "감기").comment).isEqualTo("감기")

        val history = habitQueryService.history(chatId, "약", mon, wed, wed)
        assertThat(history.days.map { it.status }).containsExactly(HabitDayStatus.MISSED, HabitDayStatus.SKIPPED, HabitDayStatus.PENDING)
        assertThat(history.rate).isZero()
        assertThat(habitQueryService.today(chatId, wed).fillable).isEmpty()
    }

    @Test
    fun `이미 완료한 기록에 쉼 버튼을 눌러도 완료 버튼처럼 기록을 그대로 두고 완료로 답한다`() {
        val habit = habitService.add(chatId, "운동", HabitScheduleText.parse("월수금 19:00"), 0, mon)
        val checkId = reminderService.checkIdOf(habit.id, mon)

        val done = send("/hb ok $checkId").text
        val rest = send("/hb rest $checkId").text

        assertThat(rest).isEqualTo(send("/hb ok $checkId").text).isEqualTo(done).startsWith("✅ 운동")
        assertThat(checkRepository.findById(checkId).orElseThrow().status).isEqualTo(HabitCheckStatus.DONE)
    }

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
        assertThatThrownBy { checkService.skip(chatId, "영어", wed, at(wed, "20:00")) }.hasMessageContaining("쉬는 기간이다옹")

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

    @Test
    fun `이름에 띄어쓰기가 있어도 따옴표로 감싸거나 그냥 써도 된다`() {
        assertThat(send("/hb add 아침  운동 평일 07:00 알림 10분전").text).contains("아침 운동 · 평일 07:00 · 10분 전 알림")
        assertThat(send("/hb add \"저녁 산책\" 매일 21:00").text).contains("저녁 산책 · 매일 21:00")
        assertThat(habitRepository.findAll().map { it.name }).containsExactlyInAnyOrder("아침 운동", "저녁 산책")

        assertThat(send("/hb done 저녁 산책 공원 한 바퀴").text).contains("✅ 저녁 산책 완료다옹", "💬 공원 한 바퀴")
        assertThat(send("/hb memo \"저녁 산책\" 비 옴").text).contains("💬 비 옴")
        assertThat(send("/hb edit 아침 운동 알림 없음").text).contains("아침 운동 · 평일 07:00 · 알림 없음")
        assertThat(send("/hb edit 아침 운동 이름 새벽 운동").text).contains("새벽 운동 · 평일 07:00")
        assertThat(send("/hb stat 저녁 산책 2").text).contains("💪 저녁 산책 · 매일 21:00")
        assertThat(send("/hb del 새벽 운동").text).contains("새벽 운동 습관과 기록을 모두 지울까옹?")
    }

    @Test
    fun `봇 명령으로 등록 · 바꾸기 · 완료 · 기록 · 지우기`() {
        assertThat(send("/hb add 운동 월수금 19:00 알림 10분전").text).contains("✅ 등록했다옹", "운동 · 월수금 19:00 · 10분 전 알림")
        assertThat(send("/hb add 약 매일 08:00").text).contains("매일 08:00 · 제시간 알림")
        assertThat(send("/hb add 산책 저녁에").text).contains("처럼 줘라옹")
        assertThat(send("/hb list").text).contains("💪 습관 2개", "운동 · 월수금 19:00")
        assertThat(send("/hb edit 운동 알림 없음").text).contains("알림 없음")
        assertThat(send("/hb edit 운동 일정 화목 07:00").text).contains("화목 07:00")

        assertThat(send("/hb done 약 물이랑").text).contains("✅ 약 완료다옹", "💬 물이랑")
        assertThat(send("/hb").text).contains("✅", "약")
        assertThat(send("/hb stat 약").text).contains("💪 약 · 매일 08:00", "월화수목금토일", "연속 1")

        assertThat(send("/hb pause 약").text).contains("⏸️ 약 은", "부터 쉰다옹", "/hb resume 약")
        assertThat(send("/hb list").text).contains("약 · 매일 08:00 · 제시간 알림 · ⏸️", "부터 쉬는 중")
        assertThat(send("/hb resume 약").text).contains("▶️ 약 다시 시작이다옹").doesNotContain("쉬는 중")

        val delete = send("/hb del 운동")
        assertThat(delete.text).contains("모두 지울까옹")
        val id = habitRepository.findAll().single { it.name == "운동" }.id
        assertThat(delete.buttons.flatten().map { it.callback }).contains("/hb delok $id")
        assertThat(send("/hb delok $id").text).contains("운동 습관을 지웠다옹")
        assertThat(habitRepository.findAll().map { it.name }).containsExactly("약")
    }

    @Test
    fun `습관 명령의 인자가 모자라거나 틀리면 사용법을 알려 준다`() {
        send("/hb add 약 매일 08:00")

        assertThat(send("/hb add").text).startsWith("/hb add <이름> <일정>")
        assertThat(send("/hb add 운동").text).startsWith("/hb add <이름> <일정>")
        assertThat(send("/hb add 운동 19:00 알림").text).startsWith("/hb add <이름> <일정>")
        assertThat(send("/hb edit 약 색깔 파랑").text).startsWith("/hb edit <습관> 일정|알림|이름 <값>")
        assertThat(send("/hb edit 약 이름").text).startsWith("/hb edit <습관> 일정|알림|이름 <값>")
        assertThat(send("/hb edit 약 schedule 화목 07:00").text).contains("약 · 화목 07:00 · 제시간 알림")
        assertThat(send("/hb edit 약 reminder 10분전").text).contains("약 · 화목 07:00 · 10분 전 알림")
        assertThat(send("/hb edit 약 name 비타민").text).contains("비타민 · 화목 07:00")
        assertThat(send("/hb memo 비타민").text).isEqualTo("/hb memo <습관> <코멘트>")
        assertThat(send("/hb stat 비타민 셋").text).isEqualTo("/hb stat <습관> [주 수]")
        assertThat(send("/hb stat 비타민 2 3").text).isEqualTo("/hb stat <습관> [주 수]")
    }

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

    @Test
    fun `기록이 없거나 이미 한 날은 되돌리기 · 코멘트 · 쉼을 거절하고, 버튼은 다시 눌러도 그대로다`() {
        val habit = habitService.add(chatId, "독서", HabitScheduleText.parse("월수금 21:00"), 0, mon)
        val now = at(mon, "21:00")

        assertThatThrownBy { checkService.undo(chatId, "독서", mon) }.hasMessage("11/30(월) 에 남긴 독서 기록이 없다옹")
        assertThatThrownBy { checkService.comment(chatId, "독서", mon, "글") }.hasMessageContaining("먼저 완료해줘라옹")
        assertThatThrownBy { checkService.skip(chatId, "독서", tue, now) }.hasMessage("12/1(화) 은 독서 하는 날이 아니다옹")
        val checkId = checkService.done(chatId, "독서", mon, null, now).checkId
        assertThatThrownBy { checkService.skip(chatId, "독서", mon, now) }.hasMessage("11/30(월) 독서 은 이미 했다옹 (되돌리려면 undo)")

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
