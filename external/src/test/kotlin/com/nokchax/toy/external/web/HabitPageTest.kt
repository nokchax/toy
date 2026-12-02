package com.nokchax.toy.external.web

import com.nokchax.toy.common.domain.habit.HabitCheckRepository
import com.nokchax.toy.common.domain.habit.HabitRepository
import com.nokchax.toy.common.domain.habit.HabitScheduleRepository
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

/** 습관 화면: 웹에서 등록 · 수정 · 삭제, 잔디 · 달성률 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class HabitPageTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val habitService: HabitService,
    @Autowired private val habitRepository: HabitRepository,
    @Autowired private val scheduleRepository: HabitScheduleRepository,
    @Autowired private val checkRepository: HabitCheckRepository,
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
        scheduleRepository.deleteAll()
        habitRepository.deleteAll()
    }

    @Test
    fun `웹에서 습관을 등록 · 수정 · 삭제한다`() {
        assertThat(get("/habits").body()).contains("습관이 없어요", "/habits/new", ">습관</a>")
        assertThat(get("/habits/new").body()).contains("습관 추가", "name=\"days\"", "value=\"MONDAY\"", "제시간 알림")

        // 요일을 고르지 않으면 매일, 알림 기본은 제시간
        val created = post("/habits", "name" to "약", "mode" to "same", "time" to "08:00", "reminder" to "0")
        assertThat(created.redirectedUrl).isEqualTo("/habits")
        val habit = habitService.list(100L).single()
        assertThat(habit).extracting("schedule", "reminder").containsExactly("매일 08:00", "제시간 알림")

        // 요일마다 다른 시각
        post("/habits/${habit.id}", "name" to "약", "mode" to "each", "time_MONDAY" to "08:00", "time_WEDNESDAY" to "08:00", "time_SATURDAY" to "10:00", "reminder" to "none")
        assertThat(habitService.get(100L, "약")).extracting("schedule", "reminder").containsExactly("월수 08:00 · 토 10:00", "알림 없음")

        val edit = get("/habits/${habit.id}/edit").body()
        assertThat(edit).contains("습관 수정", "value=\"10:00\"", "습관과 기록 지우기")
        assertThat(Regex("""id="mode-each"[^>]*checked""").containsMatchIn(edit)).isTrue()

        // 실패하면 입력한 그대로 다시
        habitService.add(100L, "운동", HabitScheduleText.parse("월수금 19:00"), 0, LocalDate.now())
        val duplicate = post("/habits", "name" to "운동", "mode" to "same", "days" to "TUESDAY", "time" to "07:00", "reminder" to "10")
        assertThat(duplicate.status).isEqualTo(200)
        assertThat(duplicate.body()).contains("이미 있는 습관이다옹: 운동", "value=\"07:00\"")
        assertThat(post("/habits", "name" to "산책", "mode" to "same", "time" to "", "reminder" to "0").body()).contains("시각을 넣어 주세요")

        // CSRF 토큰 없이는 바꿀 수 없다
        assertThat(post("/habits/${habit.id}/delete", withCsrf = false).status).isEqualTo(403)
        assertThat(post("/habits/${habit.id}/delete").redirectedUrl).isEqualTo("/habits")
        assertThat(habitService.list(100L).map { it.name }).containsExactly("운동")
    }

    @Test
    fun `습관마다 1년 잔디와 오늘 상태 · 달성률을 보여 준다`() {
        // 페이지는 앱 시계(한국 시간)로 오늘을 정한다. JVM 시간대(CI 는 UTC)로 정하면 아침에 하루가 어긋난다
        val now = ZonedDateTime.now(ZoneId.of("Asia/Seoul"))
        val today = now.toLocalDate()
        habitService.add(100L, "약", HabitScheduleText.parse("08:00"), 0, today.minusDays(2))
        habitService.done(100L, "약", today, "물이랑", now)

        val body = get("/habits").body()

        assertThat(body).contains("1 / 1", "약", "매일 08:00 · 제시간 알림", "오늘 완료", "달성 <b>33%</b>", "연속 <b>1</b>", "물이랑", "/habits.js")
        assertThat(Regex("""<span class="g-(done|made|skip|miss|today|next|off)"""").findAll(body).count()).isEqualTo(53 * 7)
        assertThat(Regex("""<span class="g-miss"""").findAll(body).count()).isEqualTo(2)
    }
}
