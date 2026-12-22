package com.nokchax.toy.bot.telegram

import com.nokchax.toy.bot.command.BotRequest
import org.telegram.telegrambots.meta.api.objects.CallbackQuery
import org.telegram.telegrambots.meta.api.objects.Update
import org.telegram.telegrambots.meta.api.objects.message.Message
import org.telegram.telegrambots.meta.api.objects.photo.PhotoSize

/** Claude 가 어차피 줄이는 크기(긴 변 1568px) 근처 */
private const val MAX_PHOTO_SIDE = 1600

fun Update.isPlainText(): Boolean = hasMessage() && message.hasText() && !message.text.trimStart().startsWith("/")

fun Update.isPhoto(): Boolean = hasMessage() && message.hasPhoto()

/** 명령이나 버튼이 아니면 null */
fun Update.toRequest(): BotRequest? {
    if (hasCallbackQuery()) return callbackQuery.toRequest()
    if (hasMessage() && message.hasText()) return message.toRequest()
    return null
}

/** 텔레그램은 같은 사진을 여러 크기로 준다. [MAX_PHOTO_SIDE] 안에서 가장 큰 것, 모두 넘으면 가장 작은 것 */
fun Message.bestPhoto(): PhotoSize = photo.filter { maxOf(it.width ?: 0, it.height ?: 0) <= MAX_PHOTO_SIDE }
    .maxByOrNull { it.area }
    ?: photo.minBy { it.area }

private val PhotoSize.area: Int get() = (width ?: 0) * (height ?: 0)

private fun CallbackQuery.toRequest(): BotRequest? {
    val pressed = message ?: return null
    return BotRequest.parse(
        text = data ?: return null,
        chatId = pressed.chatId,
        userId = from?.id,
        messageId = pressed.messageId,
        callbackQueryId = id,
    )
}

private fun Message.toRequest(): BotRequest? = BotRequest.parse(
    text = text,
    chatId = chatId,
    userId = from?.id,
    messageId = messageId,
)
