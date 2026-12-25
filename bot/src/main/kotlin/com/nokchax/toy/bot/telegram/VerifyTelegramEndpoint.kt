package com.nokchax.toy.bot.telegram

import com.nokchax.toy.bot.command.AskResponse
import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.bot.ledger.LedgerAnswerHandler
import com.nokchax.toy.bot.ledger.LedgerFormats
import com.nokchax.toy.common.config.VerifyProfile
import com.nokchax.toy.common.domain.ledger.ChatDirection
import com.nokchax.toy.common.ledger.chat.LedgerChatService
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
import java.util.concurrent.atomic.AtomicInteger

@Component
@Profile(VerifyProfile.NAME)
class VerifyTelegramEndpoint(
    private val dispatcher: CommandDispatcher,
    private val answerHandler: LedgerAnswerHandler,
    private val chatService: LedgerChatService,
    @Value("\${toy.verify.bot-port:0}") private val port: Int,
) : SmartLifecycle {
    private val log = KotlinLogging.logger {}
    private val nextMessageId = AtomicInteger(FIRST_MESSAGE_ID)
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

    fun replies(update: JsonNode): List<Map<String, Any?>> {
        val query = update.get("callback_query")
        if (query != null && !query.isNull) return buttonReplies(query)

        val message = update.get("message") ?: return emptyList()
        if (message.text().trimStart().startsWith("/")) return commandReplies(message)
        return answerReplies(message)
    }

    private fun handle(exchange: HttpExchange) {
        if (exchange.requestMethod != "POST") return exchange.reply(405, mapOf("error" to "POST only"))
        val update = runCatching { JSON.readTree(exchange.requestBody.readAllBytes()) }.getOrNull()
            ?: return exchange.reply(400, mapOf("error" to "update JSON 이 아니다"))
        exchange.reply(200, mapOf("replies" to replies(update)))
    }

    private fun buttonReplies(query: JsonNode): List<Map<String, Any?>> {
        val message = query.get("message") ?: return emptyList()
        val chatId = message.chatId()
        val messageId = message.messageId()
        val request = BotRequest.parse(query.path("data").asString(), chatId, query.userId(), messageId, query.path("id").asString("cb")) ?: return emptyList()
        return when (val response = dispatcher.dispatch(request)) {
            is TextResponse -> listOf(reply("editMessageText", chatId, messageId, response.text, response.buttons))
            is AskResponse -> listOf(ask(chatId, response))
            null -> emptyList()
        }
    }

    private fun commandReplies(message: JsonNode): List<Map<String, Any?>> {
        val request = BotRequest.parse(message.text(), message.chatId(), message.userId(), message.messageId()) ?: return emptyList()
        return when (val response = dispatcher.dispatch(request)) {
            is TextResponse -> listOf(reply("sendMessage", request.chatId, null, response.text, response.buttons))
            is AskResponse -> listOf(ask(request.chatId, response))
            null -> emptyList()
        }
    }

    /** 답장이 이 물음을 찾을 수 있게 [TelegramSender] 처럼 메시지 번호를 붙여 대화에 남긴다 */
    private fun ask(chatId: Long, response: AskResponse): Map<String, Any?> {
        val messageId = nextMessageId.getAndIncrement()
        chatService.record(chatId, ChatDirection.OUT, response.text, telegramMessageId = messageId)
        return reply("sendMessage", chatId, messageId, response.text, null) + mapOf("force_reply" to true, "input_field_placeholder" to response.placeholder)
    }

    private fun answerReplies(message: JsonNode): List<Map<String, Any?>> {
        val chatId = message.chatId()
        val text = message.text()
        if (!dispatcher.isAllowed(chatId) || text.isBlank()) return emptyList()
        val replyTo = message.path("reply_to_message").messageId().takeIf { it != 0 }
        val outcome = answerHandler.handle(chatId, replyTo, text)
        return listOfNotNull(
            outcome.answered?.telegramMessageId?.let { reply("editMessageText", chatId, it, outcome.answeredText ?: LedgerFormats.closed(outcome.answered), outcome.answeredButtons) },
            reply("sendMessage", chatId, null, outcome.reply, outcome.buttons),
        )
    }

    private fun JsonNode.chatId(): Long = path("chat").path("id").asLong()

    private fun JsonNode.userId(): Long = path("from").path("id").asLong()

    private fun JsonNode.messageId(): Int = path("message_id").asInt(0)

    private fun JsonNode.text(): String = path("text").asString("")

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
        private const val FIRST_MESSAGE_ID = 1000
        private val JSON = JsonMapper.builder().build()
    }
}
