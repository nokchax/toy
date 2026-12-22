package com.nokchax.toy.bot.telegram

import org.telegram.telegrambots.meta.api.objects.Update

/** 받은 업데이트에서 로그와 대화 기록에 남길 것 */
class ReceivedUpdate(update: Update) {
    private val message = update.message
    private val button = update.callbackQuery
    private val text = message?.text ?: message?.caption
    private val hasPhoto = message?.hasPhoto() == true
    private val repliedMessageId = message?.replyToMessage?.messageId
    private val pressedMessageId = button?.message?.messageId

    val chatId: Long? = message?.chatId ?: button?.message?.chatId
    val messageId: Int? = message?.messageId

    /** 답장한 메시지나 버튼이 달린 메시지 */
    val replyToMessageId: Int? = repliedMessageId ?: pressedMessageId

    fun chatText(): String {
        if (button != null) return "(버튼) ${button.data}"
        return listOfNotNull("(사진)".takeIf { hasPhoto }, text).joinToString(" ")
    }

    fun logFields(): Map<String, Any?> = listOfNotNull(
        "telegramType" to type(),
        (text ?: button?.data)?.let { "telegramText" to it },
        (messageId ?: pressedMessageId)?.let { "telegramMessageId" to it },
        repliedMessageId?.let { "telegramReplyTo" to it },
        message?.photo?.maxByOrNull { it.fileSize ?: 0 }?.let { "telegramPhotoBytes" to it.fileSize },
    ).toMap()

    private fun type(): String = when {
        button != null -> "버튼"
        hasPhoto -> "사진"
        else -> "글"
    }
}
