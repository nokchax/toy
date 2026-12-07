package com.nokchax.toy.common.ledger.parse

import java.util.concurrent.ConcurrentHashMap

/**
 * 알림 템플릿 하나: "{변수}" 가 들어간 알림 형식을 정규식으로 바꿔 원문과 맞춰 본다.
 *
 * 문법
 * - `{amount}` 금액 (쉼표 · 소수점). `{amount:usd}` 처럼 통화를 붙이면 그 통화
 * - `{merchant}` 가맹점 (한 줄 안에서 가능한 길게), `{paymentMethod}` 결제수단, `{installments}` 일시불 · N개월
 * - `{datetime}` 날짜와 시각 (11/29 12:34, 12.03 11:21, 11월 29일 12:34), `{currency}` USD · 달러 등
 * - 그 밖의 `{이름}` 은 한 줄 안의 글자. field_mappings 에서 조합에 쓴다 (예: paymentMethod=하나카드({card}))
 * - `{*}` 아무 글자 (줄바꿈 포함, 버린다). 받는 사람 이름 · 누적 금액 · 머리말처럼 알림마다 다른 부분
 * - 공백 · 줄바꿈은 "공백 하나 이상" 으로 본다 (텔레그램 명령으로 넣으면 줄바꿈이 공백이 된다). 붙어 있는 글자는 붙여 쓴다
 * - 원문 전체가 맞아야 한다 (앞뒤로 남는 글자가 있으면 `{*}` 로 받는다)
 */
class NotificationTemplate private constructor(
    val pattern: String,
    private val regex: Regex,
    /** 정규식 그룹 순서대로 변수 */
    val variables: List<TemplateVariable>,
) {
    /** 맞으면 변수 이름 → 값, 안 맞으면 null */
    fun match(body: String): Map<String, String>? {
        val matched = regex.matchEntire(normalize(body)) ?: return null
        return variables.mapIndexed { i, variable -> variable.name to matched.groupValues[i + 1].trim() }.toMap()
    }

    fun variable(name: String): TemplateVariable? = variables.firstOrNull { it.name == name }

    companion object {
        const val PATTERN_LENGTH = 1000
        private const val CACHE_SIZE = 1000
        private val CACHE = ConcurrentHashMap<String, NotificationTemplate>()

        /** 문자 앱이 연락처 이름 앞뒤에 붙이는 방향 제어 문자 등 보이지 않는 글자 */
        private val INVISIBLE = Regex("""[​-‏‪-‮⁦-⁩]""")

        fun visible(body: String): String = INVISIBLE.replace(body, "").trim()

        /** 맞춰 보기 전에 원문을 다듬는다: 보이지 않는 글자 · \r 을 지우고 앞뒤 공백을 자른다 */
        fun normalize(body: String): String = INVISIBLE.replace(body, "").replace("\r", "").trim()

        /** 잘못된 형식이면 BotException (사람 · Claude 가 고칠 수 있게 이유를 말한다) */
        fun compile(pattern: String): NotificationTemplate = CACHE[pattern] ?: build(pattern).also { if (CACHE.size < CACHE_SIZE) CACHE[pattern] = it }

        private fun build(pattern: String): NotificationTemplate {
            val text = normalize(pattern)
            val compiled = TemplateCompiler(text).compile()
            return NotificationTemplate(text, compiled.regex, compiled.variables)
        }
    }
}

/** hint: "{amount:usd}" 의 usd */
data class TemplateVariable(
    val name: String,
    val hint: String?,
    val regex: String,
) {
    companion object {
        private val NAME = Regex("""[A-Za-z][A-Za-z0-9]*""")

        fun of(placeholder: String): TemplateVariable {
            val name = placeholder.substringBefore(':').trim()
            val hint = placeholder.substringAfter(':', "").trim().ifEmpty { null }
            if (!NAME.matches(name)) throw InvalidTemplateException.invalidVariableName(placeholder)
            return TemplateVariable(name, hint, VariableType.regexOf(name))
        }
    }
}

private enum class VariableType(
    val variableName: String,
    val regex: String,
) {
    AMOUNT("amount", """(\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:\.\d+)?)"""),
    INSTALLMENTS("installments", """(일시불|\d{1,2}\s?개월)"""),
    DATETIME("datetime", """(\d{1,2}[/.-]\d{1,2}\s*\d{1,2}:\d{2}(?::\d{2})?|\d{1,2}월\s*\d{1,2}일\s*\d{1,2}:\d{2})"""),
    CURRENCY("currency", """([A-Z]{3}|달러|원)"""),
    MERCHANT("merchant", """([^\n]+)"""),
    ;

    companion object {
        private const val LAZY_LINE = """([^\n]+?)"""

        fun regexOf(name: String): String = entries.firstOrNull { it.variableName == name }?.regex ?: LAZY_LINE
    }
}

private class CompiledPattern(
    val regex: Regex,
    val variables: List<TemplateVariable>,
)

private class TemplateCompiler(
    private val text: String,
) {
    private val regex = StringBuilder()
    private val variables = mutableListOf<TemplateVariable>()
    private var wildcards = 0
    private var position = 0

    init {
        if (text.isEmpty()) throw InvalidTemplateException.empty()
        if (text.length > NotificationTemplate.PATTERN_LENGTH) throw InvalidTemplateException.tooLong(NotificationTemplate.PATTERN_LENGTH)
    }

    fun compile(): CompiledPattern {
        while (position < text.length) readNext()
        if (wildcards > MAX_WILDCARDS) throw InvalidTemplateException.tooManyWildcards(MAX_WILDCARDS)
        return CompiledPattern(Regex(regex.toString()), variables)
    }

    private fun readNext() {
        val c = text[position]
        when {
            c == '{' -> readPlaceholder()

            c == '}' -> throw InvalidTemplateException.unmatchedClose()

            // 텔레그램 명령으로 넣으면 줄바꿈이 공백이 되므로 공백 · 줄바꿈을 같게 본다
            c.isWhitespace() -> readWhitespace()

            else -> readLiteral(c)
        }
    }

    private fun readPlaceholder() {
        val end = text.indexOf('}', position)
        if (end < 0) throw InvalidTemplateException.unclosedBrace(text.substring(position))
        addPlaceholder(text.substring(position + 1, end).trim())
        position = end + 1
    }

    private fun addPlaceholder(placeholder: String) {
        if (placeholder == WILDCARD) return addWildcard()
        val variable = TemplateVariable.of(placeholder)
        if (variables.any { it.name == variable.name }) throw InvalidTemplateException.duplicateVariable(variable.name)
        variables += variable
        regex.append(variable.regex)
    }

    private fun addWildcard() {
        wildcards++
        regex.append(ANYTHING)
    }

    private fun readWhitespace() {
        while (position < text.length && text[position].isWhitespace()) position++
        regex.append("""\s+""")
    }

    private fun readLiteral(c: Char) {
        regex.append(Regex.escape(c.toString()))
        position++
    }

    companion object {
        private const val MAX_WILDCARDS = 6
        private const val WILDCARD = "*"
        private const val ANYTHING = """[\s\S]*?"""
    }
}
