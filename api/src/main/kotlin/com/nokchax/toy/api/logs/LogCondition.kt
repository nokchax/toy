package com.nokchax.toy.api.logs

import com.nokchax.toy.common.exception.botError

data class LogCondition(
    val app: String? = null,
    val level: String? = null,
    val transactionId: Long? = null,
    val requestId: String? = null,
    val query: String? = null,
    val minutes: Long? = null,
    val limit: Int? = null,
    val full: Boolean? = null,
) {
    val searchMinutes: Long get() = (minutes ?: DEFAULT_MINUTES).coerceIn(1, MAX_MINUTES)

    val maxLines: Int get() = (limit ?: DEFAULT_LINES).coerceIn(1, MAX_LINES)

    val textLimit: LogTextLimit get() = if (full == true) LogTextLimit.FULL else LogTextLimit.SHORT

    companion object {
        private const val DEFAULT_MINUTES = 60L
        private const val MAX_MINUTES = 14 * 24 * 60L
        private const val DEFAULT_LINES = 50
        private const val MAX_LINES = 200
    }
}

enum class LogTextLimit(private val fieldLength: Int, private val stackLength: Int) {
    SHORT(fieldLength = 500, stackLength = 1500),
    FULL(fieldLength = Int.MAX_VALUE, stackLength = Int.MAX_VALUE),
    ;

    fun clipField(value: Any?): Any? {
        if (value !is String) return value
        return clip(value, fieldLength)
    }

    fun clipStack(stack: String): String = clip(stack, stackLength)

    private fun clip(text: String, max: Int): String {
        if (text.length <= max) return text
        return "${text.take(max)} …(${text.length}자 중 앞부분. full=true 로 전부)"
    }
}

enum class LogLevel {
    TRACE,
    DEBUG,
    INFO,
    WARN,
    ERROR,
    ;

    companion object {
        fun namesAtOrAbove(level: String): List<String> = entries.drop(from(level).ordinal).map { it.name }

        private fun from(level: String): LogLevel = entries.firstOrNull { it.name == level.uppercase() }
            ?: botError("레벨은 ${entries.joinToString(" · ")} 중 하나다옹: $level")
    }
}
