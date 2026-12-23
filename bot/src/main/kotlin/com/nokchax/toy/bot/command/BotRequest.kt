package com.nokchax.toy.bot.command

import com.nokchax.toy.common.exception.botError

data class BotRequest(
    val chatId: Long,
    val userId: Long? = null,
    val messageId: Int? = null,
    val callbackQueryId: String? = null,
    val command: String,
    val args: List<String> = emptyList(),
    val options: Map<String, String> = emptyMap(),
) {
    val isCallback: Boolean get() = callbackQueryId != null

    fun arg(index: Int): String? = args.getOrNull(index)

    fun arg(index: Int, usage: String): String = arg(index) ?: botError(usage)

    fun longArg(index: Int, usage: String): Long = arg(index)?.toLongOrNull() ?: botError(usage)

    fun rest(index: Int, usage: String): String = args.drop(index).joinToString(" ").ifBlank { botError(usage) }

    fun option(name: String): String? = options[name]

    fun hasOption(name: String): Boolean = options.containsKey(name)

    fun shift(): BotRequest = copy(args = args.drop(1))

    companion object {
        fun parse(
            text: String,
            chatId: Long,
            userId: Long? = null,
            messageId: Int? = null,
            callbackQueryId: String? = null,
        ): BotRequest? {
            val line = CommandLine.parse(text) ?: return null
            return BotRequest(chatId, userId, messageId, callbackQueryId, line.command, line.args, line.options)
        }
    }
}

/** 인자가 없으면 null, 그 enum 의 이름이 아니면 사용법을 알려준다. 대소문자는 가리지 않는다 */
inline fun <reified T : Enum<T>> BotRequest.enumArg(index: Int, usage: String): T? {
    val text = arg(index) ?: return null
    return enumValues<T>().firstOrNull { it.name.equals(text, ignoreCase = true) } ?: botError(usage)
}
