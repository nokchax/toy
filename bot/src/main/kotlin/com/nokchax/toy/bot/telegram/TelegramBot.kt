package com.nokchax.toy.bot.telegram

import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.CommandRegistry
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.bot.config.TelegramProperties
import com.nokchax.toy.bot.ledger.LedgerAnswerHandler
import com.nokchax.toy.bot.ledger.LedgerFormats
import com.nokchax.toy.common.domain.ledger.ChatDirection
import com.nokchax.toy.common.ledger.chat.LedgerChatService
import com.nokchax.toy.common.logging.LogFields
import com.nokchax.toy.common.logging.withLogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.context.SmartLifecycle
import org.springframework.stereotype.Component
import org.telegram.telegrambots.longpolling.TelegramBotsLongPollingApplication
import org.telegram.telegrambots.longpolling.interfaces.LongPollingUpdateConsumer
import org.telegram.telegrambots.meta.api.objects.Update
import org.telegram.telegrambots.meta.api.objects.photo.PhotoSize
import java.util.concurrent.Executors

@Component
class TelegramBot(
    private val properties: TelegramProperties,
    private val dispatcher: CommandDispatcher,
    private val registry: CommandRegistry,
    private val sender: TelegramSender,
    private val answerHandler: LedgerAnswerHandler,
    private val chatService: LedgerChatService,
) : LongPollingUpdateConsumer,
    SmartLifecycle {

    private val log = KotlinLogging.logger {}
    private val executor = Executors.newVirtualThreadPerTaskExecutor()
    private var application: TelegramBotsLongPollingApplication? = null

    override fun start() {
        if (!properties.enabled) {
            log.warn { "toy.telegram.token 이 비어 있어서 텔레그램에 연결하지 않음 (allowed chats: ${properties.allowedChatIds})" }
            return
        }
        application = TelegramBotsLongPollingApplication().also { it.registerBot(properties.token, this) }
        sender.registerCommands(registry)
        log.info { "telegram bot started (allowed chats: ${properties.allowedChatIds})" }
    }

    override fun stop() {
        application?.close()
        application = null
        executor.shutdown()
    }

    override fun isRunning(): Boolean = application != null

    override fun consume(updates: List<Update>) {
        updates.forEach { update ->
            executor.submit {
                withLogFields(LogFields.UPDATE_ID to update.updateId) {
                    logReceived(update)
                    handle(update)
                }
            }
        }
    }

    private fun logReceived(update: Update) {
        val message = update.message
        val query = update.callbackQuery
        val chatId = message?.chatId ?: query?.message?.chatId
        withLogFields(LogFields.CHAT_ID to chatId) {
            log.atInfo {
                this.message = "텔레그램 받음"
                payload = listOfNotNull(
                    "telegramType" to when {
                        query != null -> "버튼"
                        message?.hasPhoto() == true -> "사진"
                        else -> "글"
                    },
                    (message?.text ?: message?.caption ?: query?.data)?.let { "telegramText" to it },
                    (message?.messageId ?: query?.message?.messageId)?.let { "telegramMessageId" to it },
                    message?.replyToMessage?.messageId?.let { "telegramReplyTo" to it },
                    message?.photo?.maxByOrNull { it.fileSize ?: 0 }?.let { "telegramPhotoBytes" to it.fileSize },
                ).toMap()
            }
            if (chatId != null && dispatcher.isAllowed(chatId)) {
                val text = if (query != null) "(버튼) ${query.data}" else listOfNotNull(if (message?.hasPhoto() == true) "(사진)" else null, message?.text ?: message?.caption).joinToString(" ")
                chatService.record(chatId, ChatDirection.IN, text, telegramMessageId = message?.messageId, replyToMessageId = message?.replyToMessage?.messageId ?: query?.message?.messageId)
            }
        }
    }

    private fun handle(update: Update) {
        if (update.isPlainText() || update.isPhoto()) return withLogFields(LogFields.CHAT_ID to update.message.chatId) { handleAnswer(update) }
        val request = update.toRequest() ?: return
        withLogFields(LogFields.CHAT_ID to request.chatId, LogFields.COMMAND to request.command) { handleCommand(request) }
    }

    private fun handleCommand(request: BotRequest) {
        log.info { "명령 /${request.command}${if (request.isCallback) " (버튼)" else ""}" }

        request.callbackQueryId?.let { sender.answerCallback(it) }

        val response = dispatcher.dispatch(request) as? TextResponse ?: return
        reply {
            if (request.isCallback && request.messageId != null) {
                sender.edit(request.chatId, request.messageId, response.text, response.buttons)
            } else {
                sender.send(request.chatId, response.text, response.buttons)
            }
        }
    }

    private fun reply(block: () -> Unit) {
        try {
            block()
        } catch (e: SendException) {
            if (!e.ignorable) log.warn { "응답 발송 실패: ${e.message}" }
        }
    }

    private fun Update.isPlainText(): Boolean = hasMessage() && message.hasText() && !message.text.trimStart().startsWith("/")

    private fun Update.isPhoto(): Boolean = hasMessage() && message.hasPhoto()

    private fun handleAnswer(update: Update) {
        val message = update.message
        val chatId = message.chatId
        if (!dispatcher.isAllowed(chatId)) return

        val replyTo = message.replyToMessage?.messageId
        val outcome = if (message.hasPhoto()) {
            answerHandler.handlePhoto(chatId, replyTo, message.caption) { sender.download(bestPhoto(message.photo).fileId) }
        } else {
            answerHandler.handle(chatId, replyTo, message.text)
        }
        withLogFields(LogFields.QUESTION_ID to outcome.answered?.id, LogFields.TRANSACTION_ID to outcome.answered?.transactionId) {
            log.info { "가계부 ${if (message.hasPhoto()) "사진" else "글"} 받음 → ${if (outcome.answered != null) "질문의 답" else "질문 없음"}" }
            reply {
                outcome.answered?.telegramMessageId?.let { sender.edit(chatId, it, outcome.answeredText ?: LedgerFormats.closed(outcome.answered), outcome.answeredButtons) }
                sender.send(chatId, outcome.reply, outcome.buttons)
            }
        }
    }

    /** 텔레그램은 같은 사진을 여러 크기로 준다. Claude 가 어차피 줄이는 크기(긴 변 1568px) 근처에서 가장 큰 것 */
    private fun bestPhoto(sizes: List<PhotoSize>): PhotoSize = sizes.filter { maxOf(it.width ?: 0, it.height ?: 0) <= MAX_PHOTO_SIDE }
        .maxByOrNull { (it.width ?: 0) * (it.height ?: 0) }
        ?: sizes.minBy { (it.width ?: 0) * (it.height ?: 0) }

    private fun Update.toRequest(): BotRequest? {
        if (hasCallbackQuery()) {
            val query = callbackQuery
            val message = query.message ?: return null
            return BotRequest.parse(
                text = query.data ?: return null,
                chatId = message.chatId,
                userId = query.from?.id,
                messageId = message.messageId,
                callbackQueryId = query.id,
            )
        }

        if (hasMessage() && message.hasText()) {
            return BotRequest.parse(
                text = message.text,
                chatId = message.chatId,
                userId = message.from?.id,
                messageId = message.messageId,
            )
        }

        return null
    }

    companion object {
        private const val MAX_PHOTO_SIDE = 1600
    }
}
