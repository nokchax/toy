package com.nokchax.toy.bot.command

sealed interface BotResponse

data class TextResponse(
    val text: String,
    val buttons: List<List<Button>> = emptyList(),
) : BotResponse {
    companion object {
        /** 예상 못 한 오류 */
        fun crashed(e: Exception) = TextResponse("망가졌다옹… (${e.javaClass.simpleName}) 로그를 확인해줘라옹")
    }
}

data class Button(
    val text: String,
    val callback: String,
) {
    init {
        require(fits(callback)) { "callback data 가 ${MAX_CALLBACK_BYTES}바이트를 넘음: $callback" }
    }

    companion object {
        fun fits(callback: String): Boolean = callback.toByteArray().size <= MAX_CALLBACK_BYTES

        /** 텔레그램 제한 */
        private const val MAX_CALLBACK_BYTES = 64
    }
}

fun buttons(vararg rows: List<Button>): List<List<Button>> = rows.filter { it.isNotEmpty() }
