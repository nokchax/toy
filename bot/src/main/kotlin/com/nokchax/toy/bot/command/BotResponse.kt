package com.nokchax.toy.bot.command

sealed interface BotResponse

data class TextResponse(
    val text: String,
    val buttons: List<List<Button>> = emptyList(),
) : BotResponse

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
