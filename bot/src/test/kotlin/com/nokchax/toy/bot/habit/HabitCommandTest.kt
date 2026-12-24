package com.nokchax.toy.bot.habit

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.bot.telegram.TelegramSender
import com.nokchax.toy.common.domain.habit.HabitCheckRepository
import com.nokchax.toy.common.domain.habit.HabitCheckStatus
import com.nokchax.toy.common.domain.habit.HabitRepository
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

@SpringBootTest
@ActiveProfiles("test")
class HabitCommandTest(
    @Autowired private val habitService: HabitService,
    @Autowired private val reminderService: HabitReminderService,
    @Autowired private val dispatcher: CommandDispatcher,
    @Autowired private val habitRepository: HabitRepository,
    @Autowired private val checkRepository: HabitCheckRepository,
    @Autowired private val habitCleaner: HabitCleaner,
) {
    @MockitoBean
    private lateinit var sender: TelegramSender

    private val chatId = 100L

    private fun send(text: String) = dispatcher.dispatch(BotRequest.parse(text, chatId)!!) as TextResponse

    @BeforeEach
    fun setUp() = habitCleaner.clear()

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
        assertThat(send("/hb stat 약").text).contains("💪 약 · 매일 08:00\n최근 4주 1/1 (100%) · 연속 1 · 최장 1\n월화수목금토일\n")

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
}
