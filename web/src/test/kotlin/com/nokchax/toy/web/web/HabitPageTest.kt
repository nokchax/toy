package com.nokchax.toy.web.web

import com.nokchax.toy.common.domain.habit.HabitCheckRepository
import com.nokchax.toy.common.domain.habit.HabitPauseRepository
import com.nokchax.toy.common.domain.habit.HabitRepository
import com.nokchax.toy.common.domain.habit.HabitScheduleRepository
import com.nokchax.toy.common.function.monday
import com.nokchax.toy.common.habit.HabitCheckService
import com.nokchax.toy.common.habit.HabitScheduleText
import com.nokchax.toy.common.habit.HabitService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class HabitPageTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val habitService: HabitService,
    @Autowired private val checkService: HabitCheckService,
    @Autowired private val habitRepository: HabitRepository,
    @Autowired private val scheduleRepository: HabitScheduleRepository,
    @Autowired private val checkRepository: HabitCheckRepository,
    @Autowired private val pauseRepository: HabitPauseRepository,
) {
    private fun MockHttpServletRequestBuilder.owner() = with(oauth2Login().attributes { it["id"] = "owner-naver-id" })

    private fun get(path: String): MockHttpServletResponse = mockMvc.perform(MockMvcRequestBuilders.get(path).owner()).andReturn().response

    private fun post(path: String, vararg params: Pair<String, String>, withCsrf: Boolean = true): MockHttpServletResponse {
        val request = MockMvcRequestBuilders.post(path).owner()
        params.forEach { (k, v) -> request.param(k, v) }
        if (withCsrf) request.with(csrf())
        return mockMvc.perform(request).andReturn().response
    }

    private fun MockHttpServletResponse.body() = getContentAsString(Charsets.UTF_8)

    @BeforeEach
    fun setUp() {
        checkRepository.deleteAll()
        pauseRepository.deleteAll()
        scheduleRepository.deleteAll()
        habitRepository.deleteAll()
    }

    @Test
    fun `웹에서 습관을 등록 · 수정 · 삭제한다`() {
        assertThat(get("/habits").body()).contains("습관이 없어요", "/habits/new", ">습관</a>")
        assertThat(get("/habits/new").body()).contains("습관 추가", "name=\"days\"", "value=\"MONDAY\"", "제시간 알림")

        val created = post("/habits", "name" to "약", "mode" to "same", "time" to "08:00", "reminder" to "0")
        assertThat(created.redirectedUrl).isEqualTo("/habits")
        val habit = habitService.list(100L).single()
        assertThat(habit).extracting("schedule", "reminder").containsExactly("매일 08:00", "제시간 알림")

        post("/habits/${habit.id}", "name" to "약", "mode" to "each", "time_MONDAY" to "08:00", "time_WEDNESDAY" to "08:00", "time_SATURDAY" to "10:00", "reminder" to "none")
        assertThat(habitService.get(100L, "약")).extracting("schedule", "reminder").containsExactly("월수 08:00 · 토 10:00", "알림 없음")

        val edit = get("/habits/${habit.id}/edit").body()
        assertThat(edit).contains("습관 수정", "value=\"10:00\"", "습관과 기록 지우기")
        assertThat(Regex("""id="mode-each"[^>]*checked""").containsMatchIn(edit)).isTrue()

        habitService.add(100L, "운동", HabitScheduleText.parse("월수금 19:00"), 0, LocalDate.now())
        val duplicate = post("/habits", "name" to "운동", "mode" to "same", "days" to "TUESDAY", "time" to "07:00", "reminder" to "10")
        assertThat(duplicate.status).isEqualTo(200)
        assertThat(duplicate.body()).contains("이미 있는 습관이다옹: 운동", "value=\"07:00\"")
        assertThat(post("/habits", "name" to "산책", "mode" to "same", "time" to "", "reminder" to "0").body()).contains("시각을 넣어 주세요")

        assertThat(post("/habits/${habit.id}/delete", withCsrf = false).status).isEqualTo(403)
        assertThat(post("/habits/${habit.id}/delete").redirectedUrl).isEqualTo("/habits")
        assertThat(habitService.list(100L).map { it.name }).containsExactly("운동")
    }

    @Test
    fun `습관마다 1년 잔디와 오늘 상태 · 달성률을 보여 준다`() {
        val now = ZonedDateTime.now(ZoneId.of("Asia/Seoul"))
        val today = now.toLocalDate()
        habitService.add(100L, "약", HabitScheduleText.parse("08:00"), 0, today.minusDays(2))
        checkService.done(100L, "약", today, "물이랑", now)

        val body = get("/habits").body()

        assertThat(body).contains("1 / 1", "약", "매일 08:00 · 제시간 알림", "오늘 완료", "달성 <b>33%</b>", "연속 <b>1</b>", "물이랑", "/habits.js")
        assertThat(Regex("""<span class="g-(done|made|skip|pause|miss|today|next|off)"""").findAll(body).count()).isEqualTo(53 * 7)
        assertThat(Regex("""<span class="g-miss"""").findAll(body).count()).isEqualTo(2)
    }

    @Test
    fun `쉬는 습관은 쉬는 중으로 보이고 쉬는 기간은 잔디에서 따로 보이며 오늘 할 수에 들지 않는다`() {
        val today = LocalDate.now(ZoneId.of("Asia/Seoul"))
        habitService.add(100L, "영어", HabitScheduleText.parse("08:00"), 0, today.minusDays(3))
        habitService.pause(100L, "영어", today.minusDays(1), today)

        val body = get("/habits").body()

        assertThat(body).contains("0 / 0", "매일 08:00 · 제시간 알림 · ${HabitScheduleText.date(today.minusDays(1))} 부터 쉬는 중", ">쉬는 중<", "달성 <b>0%</b>", "쉬는 기간")
        val restOfWeek = ChronoUnit.DAYS.between(today.minusDays(1), today.monday().plusWeeks(1)).toInt()
        assertThat(Regex("""<span class="g-pause"""").findAll(body).count()).isEqualTo(restOfWeek)
        assertThat(Regex("""<span class="g-miss"""").findAll(body).count()).isEqualTo(2)
    }
}
