package com.nokchax.toy.web.web

import com.nokchax.toy.common.todo.TodoCleaner
import com.nokchax.toy.common.todo.TodoService
import com.nokchax.toy.web.asOwner
import com.nokchax.toy.web.body
import com.nokchax.toy.web.getAsOwner
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TodoPageTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val todoService: TodoService,
    @Autowired private val todoCleaner: TodoCleaner,
) {
    private val chatId = 100L

    private fun contents() = todoService.list(chatId).map { it.content }

    private fun post(path: String, vararg params: Pair<String, String>): MvcResult {
        val request = MockMvcRequestBuilders.post(path).asOwner().with(csrf())
        params.forEach { (name, value) -> request.param(name, value) }
        return mockMvc.perform(request).andReturn()
    }

    /** 옮겨 간 화면. 완료 · 되돌리기 알림은 이때 한 번만 보인다 */
    private fun redirected(result: MvcResult): String {
        val request = MockMvcRequestBuilders.get(result.response.redirectedUrl!!).asOwner()
        result.flashMap.forEach { (name, value) -> request.flashAttr(name, value) }
        return mockMvc.perform(request).andReturn().response.body()
    }

    @BeforeEach
    fun setUp() = todoCleaner.clear()

    @Test
    fun `할 일을 추가하면 목록에 완료 버튼으로 나온다`() {
        assertThat(mockMvc.getAsOwner("/todos").body()).contains("0개", "할 일이 없어요", ">할 일</a>")

        val body = redirected(post("/todos", "content" to "우유 사기"))

        val milk = todoService.list(chatId).single()
        assertThat(body).contains("1개", "우유 사기", "action=\"/todos/${milk.id}/done\"").doesNotContain("할 일이 없어요")
    }

    @Test
    fun `한 번 눌러 완료하면 목록에서 없어지고, 되돌리기를 누르면 돌아온다`() {
        val milk = todoService.add(chatId, "우유 사기")

        val done = redirected(post("/todos/${milk.id}/done"))
        assertThat(contents()).isEmpty()
        assertThat(done).contains("우유 사기 완료했어요", "action=\"/todos/${milk.id}/undo\"").doesNotContain("/todos/${milk.id}/done")

        assertThat(redirected(post("/todos/${milk.id}/undo"))).contains("우유 사기 되돌렸어요").doesNotContain("/todos/${milk.id}/undo")
        assertThat(contents()).containsExactly("우유 사기")
    }

    @Test
    fun `이미 있는 할 일은 적은 글을 그대로 둔 채 이유를 보여 준다`() {
        todoService.add(chatId, "우유 사기")

        val rejected = post("/todos", "content" to "우유 사기").response

        assertThat(rejected.status).isEqualTo(200)
        assertThat(rejected.body()).contains("이미 있는 할 일이다옹: 우유 사기", "value=\"우유 사기\"")
        assertThat(contents()).containsExactly("우유 사기")
    }

    @Test
    fun `글을 고치면 완료되지 않고 내용만 바뀐다`() {
        val milk = todoService.add(chatId, "우유 사기")
        assertThat(mockMvc.getAsOwner("/todos").body()).contains("action=\"/todos/${milk.id}/edit\"").doesNotContain("open=\"open\"")

        val edited = redirected(post("/todos/${milk.id}/edit", "content" to "우유 2개 사기"))

        assertThat(edited).contains("고쳤어요: 우유 2개 사기", "1개").doesNotContain("/todos/${milk.id}/undo")
        assertThat(contents()).containsExactly("우유 2개 사기")
    }

    @Test
    fun `고치지 못하면 적은 글을 그대로 둔 채 그 고치기 칸을 열어 이유를 보여 준다`() {
        val milk = todoService.add(chatId, "우유 사기")
        todoService.add(chatId, "세탁소 들르기")

        val rejected = post("/todos/${milk.id}/edit", "content" to "세탁소 들르기").response

        assertThat(rejected.status).isEqualTo(200)
        assertThat(rejected.body()).contains("이미 있는 할 일이다옹: 세탁소 들르기").containsOnlyOnce("open=\"open\"")
        assertThat(rejected.body().substringAfter("open=\"open\"").substringBefore("</details>")).contains("/todos/${milk.id}/edit", "value=\"세탁소 들르기\"")
        assertThat(contents()).containsExactly("우유 사기", "세탁소 들르기")
    }

    @Test
    fun `그사이 완료한 할 일을 고치면 이유를 보여 준다`() {
        val milk = todoService.add(chatId, "우유 사기")
        post("/todos/${milk.id}/done")

        assertThat(post("/todos/${milk.id}/edit", "content" to "두유 사기").response.body()).contains("완료한 할 일은 고칠 수 없다옹")
    }

    @Test
    fun `csrf 토큰 없이는 완료되지 않는다`() {
        val milk = todoService.add(chatId, "우유 사기")

        val response = mockMvc.perform(MockMvcRequestBuilders.post("/todos/${milk.id}/done").asOwner()).andReturn().response

        assertThat(response.status).isEqualTo(403)
        assertThat(contents()).containsExactly("우유 사기")
    }
}
