package com.nokchax.toy.common.domain.crawl

import com.nokchax.toy.common.exception.botError

enum class SelectorType {
    CSS,
    XPATH,
}

enum class NotifyMode(
    val description: String,
    private vararg val aliases: String,
    private val title: (name: String, count: Int) -> String,
) {
    NEW_ITEMS("처음 보는 항목이 생기면", "new", title = { name, count -> "🔔 [$name] 새 항목 ${count}개" }),
    CHANGED("결과가 바뀌면", "changed", "change", title = { name, count -> "🔄 [$name] 결과가 바뀌었다옹 (${count}개)" }),
    ALWAYS("실행할 때마다", "always", title = { name, count -> "📋 [$name] ${count}개" }),
    ;

    /** 알림 첫 줄 */
    fun titleOf(name: String, count: Int): String = title(name, count)

    companion object {
        fun from(value: String): NotifyMode = entries.firstOrNull { it.named(value, it.aliases) }
            ?: botError("알림 모드는 ${entries.joinToString { it.aliases.first() }} 중 하나다옹")
    }
}

enum class FetchMethod(val description: String, private vararg val aliases: String) {
    HTTP("HTTP 요청", "http"),
    BROWSER("브라우저", "browser", "chrome"),
    ;

    val keyword: String get() = aliases.first()

    companion object {
        fun from(value: String): FetchMethod = entries.firstOrNull { it.named(value, it.aliases) }
            ?: botError("가져오기 방식은 ${entries.joinToString { it.keyword }} 중 하나다옹")
    }
}

enum class FilterField {
    TEXT,
    URL,
    ;

    companion object {
        fun from(value: String): FilterField = entries.firstOrNull { it.name.equals(value, true) } ?: botError("필터 대상은 text, url 중 하나다옹")
    }
}

enum class FilterOp(
    private vararg val aliases: String,
    private val test: (value: String, pattern: String) -> Boolean,
) {
    CONTAINS("contains", "has", test = { value, pattern -> value.contains(pattern, ignoreCase = true) }),
    NOT_CONTAINS("not_contains", "exclude", "excludes", test = { value, pattern -> !value.contains(pattern, ignoreCase = true) }),
    EQUALS("equals", "eq", test = { value, pattern -> value.equals(pattern, ignoreCase = true) }),
    NOT_EQUALS("not_equals", "ne", test = { value, pattern -> !value.equals(pattern, ignoreCase = true) }),
    STARTS_WITH("starts_with", "starts", test = { value, pattern -> value.startsWith(pattern, ignoreCase = true) }),
    ENDS_WITH("ends_with", "ends", test = { value, pattern -> value.endsWith(pattern, ignoreCase = true) }),
    REGEX("regex", "re", test = { value, pattern -> Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(value) }),
    ;

    val keyword: String get() = aliases.first()

    fun matches(value: String, pattern: String): Boolean = test(value, pattern)

    fun validate(pattern: String) {
        if (pattern.isBlank()) botError("필터 값이 비어있다옹")
        if (this == REGEX) {
            runCatching { Regex(pattern) }.onFailure { botError("정규식이 잘못됐다옹: $pattern") }
        }
    }

    companion object {
        fun from(value: String): FilterOp = entries.firstOrNull { it.named(value, it.aliases) }
            ?: botError("필터 조건은 ${entries.joinToString { it.keyword }} 중 하나다옹")
    }
}

enum class CrawlStatus {
    SUCCESS,
    FAILURE,
}

private fun Enum<*>.named(value: String, aliases: Array<out String>): Boolean = name.equals(value, true) || aliases.any { it.equals(value, true) }
