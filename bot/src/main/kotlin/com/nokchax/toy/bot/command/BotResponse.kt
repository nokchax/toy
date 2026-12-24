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
    /** 텔레그램 제한 64바이트. */
    val callback: String,
) {
    init {
        require(callback.toByteArray().size <= 64) { "callback data 가 64바이트를 넘음: $callback" }
    }
}

fun buttons(vararg rows: List<Button>): List<List<Button>> = rows.filter { it.isNotEmpty() }
