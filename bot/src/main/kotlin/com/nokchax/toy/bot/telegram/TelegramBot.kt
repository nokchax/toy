package com.nokchax.toy.bot.telegram

import com.nokchax.toy.bot.command.AskResponse
import com.nokchax.toy.bot.command.BotRequest
import com.nokchax.toy.bot.command.CommandDispatcher
import com.nokchax.toy.bot.command.CommandRegistry
import com.nokchax.toy.bot.command.TextResponse
import com.nokchax.toy.bot.config.TelegramProperties
import com.nokchax.toy.bot.ledger.AnswerOutcome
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
import org.telegram.telegrambots.meta.api.objects.message.Message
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
            executor.execute {
                withLogFields(LogFields.UPDATE_ID to update.updateId) { process(update) }
            }
        }
    }

    private fun process(update: Update) {
        val received = ReceivedUpdate(update)
        try {
            record(received)
            handle(update)
        } catch (e: Exception) {
            withLogFields(LogFields.CHAT_ID to received.chatId) {
                log.error(e) { "텔레그램 처리 실패" }
                replyCrashed(received.chatId, e)
            }
        }
    }

    private fun replyCrashed(chatId: Long?, e: Exception) {
        if (chatId == null || !dispatcher.isAllowed(chatId)) return
        sendQuietly { sender.send(chatId, TextResponse.crashed(e).text) }
    }

    private fun record(received: ReceivedUpdate) = withLogFields(LogFields.CHAT_ID to received.chatId) {
        log.atInfo {
            message = "텔레그램 받음"
            payload = received.logFields()
        }
        val chatId = received.chatId
        if (chatId != null && dispatcher.isAllowed(chatId)) {
            chatService.record(chatId, ChatDirection.IN, received.chatText(), telegramMessageId = received.messageId, replyToMessageId = received.replyToMessageId)
        }
    }

    private fun handle(update: Update) {
        if (update.isPlainText() || update.isPhoto()) return withLogFields(LogFields.CHAT_ID to update.message.chatId) { handleAnswer(update.message) }
        val request = update.toRequest() ?: return
        withLogFields(LogFields.CHAT_ID to request.chatId, LogFields.COMMAND to request.command) { handleCommand(request) }
    }

    private fun handleCommand(request: BotRequest) {
        log.info { "명령 /${request.command}${if (request.isCallback) " (버튼)" else ""}" }

        request.callbackQueryId?.let { sender.answerCallback(it) }

        val response = dispatcher.dispatch(request) ?: return
        sendQuietly {
            when (response) {
                is TextResponse -> replyText(request, response)
                is AskResponse -> sender.ask(request.chatId, response.text, response.placeholder)
            }
        }
    }

    private fun replyText(request: BotRequest, response: TextResponse) {
        if (request.isCallback && request.messageId != null) {
            sender.edit(request.chatId, request.messageId, response.text, response.buttons)
        } else {
            sender.send(request.chatId, response.text, response.buttons)
        }
    }

    private fun handleAnswer(message: Message) {
        val chatId = message.chatId
        if (!dispatcher.isAllowed(chatId)) return

        val outcome = answer(message)
        withLogFields(LogFields.QUESTION_ID to outcome.answered?.id, LogFields.TRANSACTION_ID to outcome.answered?.transactionId) {
            log.info { "가계부 ${if (message.hasPhoto()) "사진" else "글"} 받음 → ${if (outcome.answered != null) "질문의 답" else "질문 없음"}" }
            sendQuietly { reply(chatId, outcome) }
        }
    }

    private fun answer(message: Message): AnswerOutcome {
        val replyTo = message.replyToMessage?.messageId
        if (message.hasPhoto()) return answerHandler.handlePhoto(message.chatId, replyTo, message.caption) { sender.download(message.bestPhoto().fileId) }
        return answerHandler.handle(message.chatId, replyTo, message.text)
    }

    /** 답한 질문이 있으면 그 질문 메시지도 답으로 바꾼다 */
    private fun reply(chatId: Long, outcome: AnswerOutcome) {
        outcome.answered?.telegramMessageId?.let { sender.edit(chatId, it, outcome.answeredText ?: LedgerFormats.closed(outcome.answered), outcome.answeredButtons) }
        sender.send(chatId, outcome.reply, outcome.buttons)
    }

    private fun sendQuietly(send: () -> Unit) {
        try {
            send()
        } catch (e: SendException) {
            if (!e.ignorable) log.warn { "응답 발송 실패: ${e.message}" }
        }
    }
}
