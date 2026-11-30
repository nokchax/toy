package com.nokchax.toy.bot.telegram

import com.nokchax.toy.bot.command.Button
import com.nokchax.toy.bot.command.CommandRegistry
import com.nokchax.toy.bot.config.TelegramProperties
import com.nokchax.toy.common.domain.ledger.ChatDirection
import com.nokchax.toy.common.ledger.LedgerChatService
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
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow
import org.telegram.telegrambots.meta.exceptions.TelegramApiException
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

/**
 * 텔레그램으로 메시지를 보내는 유일한 창구.
 * 명령어 응답과 크롤 알림 모두 여기를 거치므로 전송 한도(같은 채팅 초당 1건)를 한곳에서 지킨다.
 */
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

    /** 보낸 메시지의 id 를 돌려준다 (가계부 질문은 이 id 로 답장을 잇는다) */
    fun send(chatId: Long, text: String, buttons: List<List<Button>> = emptyList(), preview: Boolean = false): Int = throttled(chatId) {
        client.execute(
            SendMessage.builder()
                .chatId(chatId)
                .text(text)
                .disableWebPagePreview(!preview)
                .apply { if (buttons.isNotEmpty()) replyMarkup(buttons.toMarkup()) }
                .build(),
        ).messageId.also { logSent("보냄", chatId, it, text, buttons) }
    }

    /** 보낸 · 고친 메시지를 그대로 남긴다 (글 · 버튼). 실패는 부른 쪽이 남긴다 */
    private fun logSent(action: String, chatId: Long, messageId: Int, text: String, buttons: List<List<Button>>) = withLogFields(LogFields.CHAT_ID to chatId) {
        log.atInfo {
            message = "텔레그램 $action (message=$messageId)"
            payload = mapOf(
                "telegram.message_id" to messageId,
                "telegram.text" to clipForLog(text.toByteArray()),
                "telegram.buttons" to buttons.flatten().joinToString(" | ") { "${it.text} → ${it.callback}" },
            )
        }
        // 최근 대화. 관련 결제는 지금 처리 중인 결제(MDC) 또는 버튼(/lg del 7 등)에서
        val transactionId = MDC.get(LogFields.TRANSACTION_ID)?.toLongOrNull() ?: buttons.flatten().firstNotNullOfOrNull { TRANSACTION_BUTTON.find(it.callback)?.groupValues?.get(1)?.toLongOrNull() }
        chatService.record(chatId, ChatDirection.OUT, if (action == "보냄") text else "(메시지 고침) $text", telegramMessageId = messageId, transactionId = transactionId)
    }

    /** 받은 사진 파일 (가계부 사진 답). 저장하지 않고 메모리에서만 쓴다 */
    fun download(fileId: String): ByteArray = try {
        val file = client.execute(GetFile.builder().fileId(fileId).build())
        client.downloadFileAsStream(file).use { it.readBytes() }
    } catch (e: TelegramApiException) {
        throw SendException("사진을 받지 못함: ${e.message}", permanent = false, cause = e)
    }

    fun edit(chatId: Long, messageId: Int, text: String, buttons: List<List<Button>> = emptyList()) {
        throttled(chatId) { editMessage(chatId, messageId, text, buttons) }
        logSent("고침", chatId, messageId, text, buttons)
    }

    private fun editMessage(chatId: Long, messageId: Int, text: String, buttons: List<List<Button>>) {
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

    /** 버튼을 누른 뒤 도는 로딩 표시를 끈다. 실패해도 무시. */
    fun answerCallback(callbackQueryId: String) {
        try {
            client.execute(AnswerCallbackQuery.builder().callbackQueryId(callbackQueryId).build())
        } catch (e: TelegramApiException) {
            log.debug { "answerCallback failed: ${e.message}" }
        }
    }

    /** 텔레그램 입력창의 "/" 메뉴에 명령어 목록을 등록한다. */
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

    companion object {
        private const val MIN_INTERVAL_MS = 1_000L

        /** 결제 id 를 받는 버튼 (/lg del 7, /lg items 7, /lg recat 7 …) */
        private val TRANSACTION_BUTTON = Regex("""^/lg (?:del|delok|items|recat|setcat) (\d+)""")
    }
}

class SendException(
    message: String,
    /** 다시 보내도 소용없는 실패 (봇 차단, 잘못된 요청) */
    val permanent: Boolean,
    val retryAfter: Duration? = null,
    /** "내용이 같아서 수정할 게 없음" 처럼 무시해도 되는 실패 */
    val ignorable: Boolean = false,
    cause: Throwable? = null,
) : RuntimeException(message, cause)
