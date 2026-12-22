package com.nokchax.toy.bot.command

/** 명령 한 줄을 이름 · 인자 · 옵션(-이름 값)으로 나눈 것 */
internal data class CommandLine(val command: String, val args: List<String>, val options: Map<String, String>) {
    private data class Token(val raw: String, val quoted: Boolean) {
        /** 따옴표로 감싼 글은 -로 시작해도 옵션이 아니다 */
        val optionName: String? get() = if (quoted) null else OPTION.matchEntire(raw)?.groupValues?.get(1)?.lowercase()
    }

    companion object {
        /** 명령이 아니면 null */
        fun parse(text: String): CommandLine? {
            if (!text.startsWith("/")) return null
            val tokens = tokenize(text)
            val command = tokens.first().raw.removePrefix("/").substringBefore('@').lowercase()
            if (command.isBlank()) return null

            val args = mutableListOf<String>()
            val options = linkedMapOf<String, String>()
            val remaining = ArrayDeque(tokens.drop(1))
            while (remaining.isNotEmpty()) {
                val token = remaining.removeFirst()
                val option = token.optionName
                if (option == null) args.add(token.raw) else options[option] = takeOptionValue(remaining)
            }
            return CommandLine(command, args, options)
        }

        private fun takeOptionValue(remaining: ArrayDeque<Token>): String {
            val next = remaining.firstOrNull()
            if (next == null || next.optionName != null) return NO_VALUE
            return remaining.removeFirst().raw
        }

        private fun tokenize(text: String): List<Token> {
            val tokens = mutableListOf<Token>()
            val current = StringBuilder()
            var closingQuote: Char? = null
            var quoted = false

            fun flush() {
                if (current.isNotEmpty() || quoted) tokens.add(Token(current.toString(), quoted))
                current.clear()
                quoted = false
            }

            for (char in text.trim()) {
                when {
                    char == closingQuote -> closingQuote = null

                    closingQuote != null -> current.append(char)

                    char in CLOSING_QUOTES -> {
                        closingQuote = CLOSING_QUOTES[char]
                        quoted = true
                    }

                    char.isWhitespace() -> flush()

                    else -> current.append(char)
                }
            }
            flush()

            return tokens
        }

        private const val NO_VALUE = "true"
        private val OPTION = Regex("^-([a-zA-Z][\\w-]*)$")

        /** 여는 따옴표 → 닫는 따옴표. 아이폰은 “ ” 를 넣는다 */
        private val CLOSING_QUOTES = mapOf('"' to '"', '\'' to '\'', '“' to '”', '”' to '”')
    }
}
