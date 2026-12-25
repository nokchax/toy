package com.nokchax.toy.bot.telegram

import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.bot.command.CommandRegistry
import com.nokchax.toy.bot.config.TelegramProperties
import com.nokchax.toy.common.domain.ledger.ChatDirection
import com.nokchax.toy.common.ledger.chat.LedgerChatService
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.clipForLog
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.slf4j.MDC
import org.springframework.stereotype.Component
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery
import org.telegram.telegrambots.meta.api.methods.GetFile
import org.telegram.telegrambots.meta.api.methods.commands.SetMyCommands
import org.telegram.telegrambots.meta.api.methods.send.SendMessage
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText
import org.telegram.telegrambots.meta.api.objects.commands.BotCommand
import org.telegram.telegrambots.meta.api.objects.replykeyboard.ForceReplyKeyboard
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow
import org.telegram.telegrambots.meta.exceptions.TelegramApiException
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

@Component
class TelegramSender(
    private val properties: TelegramProperties,
    private val chatService: LedgerChatService,
) {
    private val log = KotlinLogging.logger {}
    private val client by lazy { OkHttpTelegramClient(properties.token) }
    private val lastSentAt = ConcurrentHashMap<Long, Long>()
    private val locks = ConcurrentHashMap<Long, Any>()

    val enabled: Boolean get() = properties.enabled

    fun send(chatId: Long, text: String, buttons: List<List<Button>> = emptyList(), preview: Boolean = false): Int = throttled(chatId) {
        client.execute(
            SendMessage.builder()
                .chatId(chatId)
                .text(text)
                .disableWebPagePreview(!preview)
                .apply { if (buttons.isNotEmpty()) replyMarkup(buttons.toMarkup()) }
                .build(),
        ).messageId.also { logSent(SentAction.SENT, chatId, it, text, buttons) }
    }

    /** 답장을 받을 물음을 보낸다. 받는 쪽 입력창이 이 메시지에 답장하는 상태로 열린다 */
    fun ask(chatId: Long, text: String, placeholder: String): Int = throttled(chatId) {
        client.execute(
            SendMessage.builder()
                .chatId(chatId)
                .text(text)
                .disableWebPagePreview(true)
                .replyMarkup(ForceReplyKeyboard.builder().forceReply(true).inputFieldPlaceholder(placeholder).build())
                .build(),
        ).messageId.also { logSent(SentAction.SENT, chatId, it, text, emptyList()) }
    }

    fun download(fileId: String): ByteArray = try {
        val file = client.execute(GetFile.builder().fileId(fileId).build())
        client.downloadFileAsStream(file).use { it.readBytes() }
    } catch (e: TelegramApiException) {
        throw SendException("사진을 받지 못함: ${e.message}", permanent = false, cause = e)
    }

    fun edit(chatId: Long, messageId: Int, text: String, buttons: List<List<Button>> = emptyList()) {
        throttled(chatId) {
            client.execute(
                EditMessageText.builder()
                    .chatId(chatId)
                    .messageId(messageId)
                    .text(text)
                    .disableWebPagePreview(true)
                    .apply { if (buttons.isNotEmpty()) replyMarkup(buttons.toMarkup()) }
                    .build(),
            )
        }
        logSent(SentAction.EDITED, chatId, messageId, text, buttons)
    }

    /** 버튼을 누른 뒤 도는 로딩 표시를 끈다. */
    fun answerCallback(callbackQueryId: String) {
        try {
            client.execute(AnswerCallbackQuery.builder().callbackQueryId(callbackQueryId).build())
        } catch (e: TelegramApiException) {
            log.debug { "answerCallback failed: ${e.message}" }
        }
    }

    fun registerCommands(registry: CommandRegistry) {
        try {
            client.execute(
                SetMyCommands.builder()
                    .commands(registry.commands.map { BotCommand(it.name, it.description.ifBlank { it.name }) })
                    .build(),
            )
        } catch (e: TelegramApiException) {
            log.warn { "setMyCommands failed: ${e.message}" }
        }
    }

    private fun logSent(action: SentAction, chatId: Long, messageId: Int, text: String, buttons: List<List<Button>>) = withLogFields(LogFields.CHAT_ID to chatId) {
        log.atInfo {
            message = "텔레그램 ${action.label}"
            payload = mapOf(
                "telegramMessageId" to messageId,
                "telegramText" to clipForLog(text.toByteArray()),
                "telegramButtons" to buttons.flatten().joinToString(" | ") { "${it.text} → ${it.callback}" },
            )
        }
        chatService.record(chatId, ChatDirection.OUT, action.chatPrefix + text, telegramMessageId = messageId, transactionId = transactionIdOf(buttons))
    }

    /** 로그 문맥에 결제가 없으면 버튼 명령에서 찾는다 */
    private fun transactionIdOf(buttons: List<List<Button>>): Long? = MDC.get(LogFields.TRANSACTION_ID)?.toLongOrNull()
        ?: buttons.flatten().firstNotNullOfOrNull { TRANSACTION_BUTTON.find(it.callback)?.groupValues?.get(1)?.toLongOrNull() }

    private fun <T> throttled(chatId: Long, block: () -> T): T {
        synchronized(locks.computeIfAbsent(chatId) { Any() }) {
            val wait = (lastSentAt[chatId] ?: 0) + MIN_INTERVAL_MS - System.currentTimeMillis()
            if (wait > 0) Thread.sleep(wait)
            try {
                return block()
            } catch (e: TelegramApiRequestException) {
                throw e.toSendException()
            } catch (e: TelegramApiException) {
                throw SendException("${e.javaClass.simpleName}: ${e.message}", permanent = false, cause = e)
            } finally {
                lastSentAt[chatId] = System.currentTimeMillis()
            }
        }
    }

    private fun TelegramApiRequestException.toSendException(): SendException {
        val description = apiResponse ?: message ?: "알 수 없는 오류"
        return when {
            description.contains("message is not modified") -> SendException(description, permanent = true, ignorable = true)
            errorCode == 429 -> SendException(description, permanent = false, retryAfter = parameters?.retryAfter?.let { Duration.ofSeconds(it.toLong()) })
            errorCode == 403 || errorCode == 400 -> SendException(description, permanent = true)
            else -> SendException(description, permanent = false)
        }.also { it.initCause(this) }
    }

    private fun List<List<Button>>.toMarkup(): InlineKeyboardMarkup = InlineKeyboardMarkup(
        map { row ->
            InlineKeyboardRow(row.map { InlineKeyboardButton.builder().text(it.text).callbackData(it.callback).build() })
        },
    )

    private enum class SentAction(val label: String, val chatPrefix: String) {
        SENT("보냄", ""),
        EDITED("고침", "(메시지 고침) "),
    }

    companion object {
        // 텔레그램 전송 한도(같은 채팅 초당 1건)
        private const val MIN_INTERVAL_MS = 1_000L
        private val TRANSACTION_BUTTON = Regex("""^/lg (?:del|delok|items|recat|setcat) (\d+)""")
    }
}
