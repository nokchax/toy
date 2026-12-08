package com.nokchax.toy.bot.telegram

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.bot.ledger.LedgerAnswerHandler
import com.nokchax.toy.bot.ledger.LedgerFormats
import com.nokchax.toy.common.config.VerifyProfile
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.SmartLifecycle
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * `verify` 프로필에서만 여는 입구: 가짜 텔레그램 업데이트(JSON)를 받아 TelegramBot 과 같은 처리기(명령 · 버튼 · 답)에 넣고,
 * 봇이 텔레그램으로 보냈을 답을 발송하지 않고 그대로 돌려준다. 토큰 · 텔레그램 연결이 없다.
 * 루프백(127.0.0.1)에만 열고, 운영에서는 이 빈이 없다 (VerifyProfile 이 운영에서 verify 를 켜지 못하게 막는다).
 *
 * POST http://127.0.0.1:<toy.verify.bot-port>/verify/telegram/update
 *   {"update_id":1,"message":{"message_id":10,"chat":{"id":1001},"from":{"id":1001},"text":"/lg list"}}
 *   {"update_id":2,"callback_query":{"id":"cb1","data":"/hb done 1","message":{"message_id":11,"chat":{"id":1001}}}}
 * → {"replies":[{"method":"sendMessage","chat_id":1001,"text":"…","buttons":[[{"text":"…","callback_data":"…"}]]}]}
 */
@Component
@Profile(VerifyProfile.NAME)
class VerifyTelegramEndpoint(
    private val dispatcher: CommandDispatcher,
    private val answerHandler: LedgerAnswerHandler,
    @Value("\${toy.verify.bot-port:0}") private val port: Int,
) : SmartLifecycle {
    private val log = KotlinLogging.logger {}
    private var server: HttpServer? = null

    override fun start() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0).apply {
            createContext(PATH) { exchange -> exchange.use { handle(it) } }
            start()
        }
        log.warn { "verify 프로필: 가짜 텔레그램 업데이트 입구를 연다 http://127.0.0.1:${boundPort()}$PATH (실제 발송 없음)" }
    }

    override fun stop() {
        server?.stop(0)
        server = null
    }

    override fun isRunning(): Boolean = server != null

    fun boundPort(): Int = server?.address?.port ?: 0

    private fun handle(exchange: HttpExchange) {
        if (exchange.requestMethod != "POST") return exchange.reply(405, mapOf("error" to "POST only"))
        val update = runCatching { JSON.readTree(exchange.requestBody.readAllBytes()) }.getOrNull()
            ?: return exchange.reply(400, mapOf("error" to "update JSON 이 아니다"))
        exchange.reply(200, mapOf("replies" to replies(update)))
    }

    /** TelegramBot.handle 과 같은 갈래: 버튼 → 명령, "/" 글 → 명령, 그 밖의 글 → 가계부 답 */
    fun replies(update: JsonNode): List<Map<String, Any?>> {
        val query = update.get("callback_query")
        if (query != null && !query.isNull) {
            val message = query.get("message") ?: return emptyList()
            val chatId = message.path("chat").path("id").asLong()
            val messageId = message.path("message_id").asInt()
            val request = BotRequest.parse(query.path("data").asString(), chatId, query.path("from").path("id").asLong(), messageId, query.path("id").asString("cb")) ?: return emptyList()
            val response = dispatcher.dispatch(request) as? TextResponse ?: return emptyList()
            return listOf(reply("editMessageText", chatId, messageId, response.text, response.buttons))
        }

        val message = update.get("message") ?: return emptyList()
        val chatId = message.path("chat").path("id").asLong()
        val text = message.path("text").asString("")
        if (text.trimStart().startsWith("/")) {
            val request = BotRequest.parse(text, chatId, message.path("from").path("id").asLong(), message.path("message_id").asInt()) ?: return emptyList()
            val response = dispatcher.dispatch(request) as? TextResponse ?: return emptyList()
            return listOf(reply("sendMessage", chatId, null, response.text, response.buttons))
        }

        if (!dispatcher.isAllowed(chatId) || text.isBlank()) return emptyList()
        val replyTo = message.path("reply_to_message").path("message_id").asInt(0).takeIf { it != 0 }
        val outcome = answerHandler.handle(chatId, replyTo, text)
        return listOfNotNull(
            outcome.answered?.telegramMessageId?.let { reply("editMessageText", chatId, it, outcome.answeredText ?: LedgerFormats.closed(outcome.answered), outcome.answeredButtons) },
            reply("sendMessage", chatId, null, outcome.reply, outcome.buttons),
        )
    }

    private fun reply(method: String, chatId: Long, messageId: Int?, text: String, buttons: List<List<Button>>?) = mapOf(
        "method" to method,
        "chat_id" to chatId,
        "message_id" to messageId,
        "text" to text,
        "buttons" to buttons.orEmpty().map { row -> row.map { mapOf("text" to it.text, "callback_data" to it.callback) } },
    )

    private fun HttpExchange.reply(status: Int, body: Any) {
        val bytes = JSON.writeValueAsBytes(body)
        responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.write(bytes)
    }

    companion object {
        const val PATH = "/verify/telegram/update"
        private val JSON = JsonMapper.builder().build()
    }
}
