package com.nokchax.toy.bot.telegram

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

/** verify 프로필: 가짜 텔레그램 업데이트를 루프백 입구로 넣으면 봇이 보낼 답을 돌려준다 (발송 없음) */
@SpringBootTest(properties = ["server.address=127.0.0.1", "toy.verify.bot-port=0"])
@ActiveProfiles("test", "verify")
class VerifyTelegramEndpointTest(
    @Autowired private val endpoint: VerifyTelegramEndpoint,
) {
    private val client = HttpClient.newHttpClient()

    private fun post(body: String) = client.send(
        HttpRequest.newBuilder(URI("http://127.0.0.1:${endpoint.boundPort()}${VerifyTelegramEndpoint.PATH}"))
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    @Test
    fun `명령 업데이트를 넣으면 봇이 보낼 답을 돌려준다`() {
        val response = post("""{"update_id":1,"message":{"message_id":10,"chat":{"id":100},"from":{"id":100},"text":"/cr list"}}""")

        assertThat(response.statusCode()).isEqualTo(200)
        assertThat(response.body()).contains("\"method\":\"sendMessage\"", "\"chat_id\":100", "등록된 크롤이 없다옹")
    }

    @Test
    fun `허용되지 않은 채팅은 답이 없다`() {
        val response = post("""{"update_id":2,"message":{"message_id":11,"chat":{"id":999},"text":"/cr list"}}""")

        assertThat(response.body()).isEqualTo("""{"replies":[]}""")
    }

    @Test
    fun `JSON 이 아니면 400`() {
        assertThat(post("not json").statusCode()).isEqualTo(400)
    }
}
