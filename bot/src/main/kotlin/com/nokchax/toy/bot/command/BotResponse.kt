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

/** 답장을 받아야 하는 물음. 새 메시지로 보내고 입력창을 답장 상태로 연다. [placeholder] 는 빈 입력창에 흐리게 보이는 글 */
data class AskResponse(
    val text: String,
    val placeholder: String,
) : BotResponse {
    init {
        require(placeholder.length in 1..MAX_PLACEHOLDER) { "placeholder 는 1~${MAX_PLACEHOLDER}자: $placeholder" }
    }

    companion object {
        /** 텔레그램 제한 */
        const val MAX_PLACEHOLDER = 64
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
